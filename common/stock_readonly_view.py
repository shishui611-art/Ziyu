"""Owned, read-only block views on distinct devices, without provider mutation.

NoMount can replace inode operations, and overlay providers (e.g. Mountify,
meta-overlayfs, Magic Mount or self-mount) stack an overlay/tmpfs mount on top
of /system/fonts. A read-only loop over the underlying *mounted* ROM block
device creates separate inodes from the untouched partition image. Only
font/config directory readers use this view.
"""
from __future__ import annotations

import ctypes
import errno
import fcntl
import os
from pathlib import Path
import re
import shutil
import stat
import struct
import subprocess
import tempfile

_STOCK_FS_TYPES = frozenset({'erofs', 'ext4'})
_LOOP_DEVICE_RE = re.compile(r'/dev/(?:block/)?loop[0-9]+')
_DEV_ID_RE = re.compile(r'[0-9]+:[0-9]+')
_DEVNAME_RE = re.compile(r'[A-Za-z0-9._-]+')


class StockViewIntegrityError(RuntimeError):
    """An owned view or its cleanup could not be proven safe."""


class StockReadonlyView:
    def __init__(self):
        self.libc = None
        self.base = None
        self.views = {}
        self.erofs_readers = {}
        self.erofs_roots = {}
        self.owned = []

    @staticmethod
    def _unescape(value):
        return re.sub(r"\\([0-7]{3})", lambda m: chr(int(m[1], 8)), value)

    @classmethod
    def _resolve_block_device(cls, source: str, dev_id: str) -> tuple[Path, os.stat_result] | None:
        candidates: list[Path] = []
        if source.startswith('/'):
            candidates.append(Path(source))
        if _DEV_ID_RE.fullmatch(dev_id):
            uevent = Path('/sys/dev/block') / dev_id / 'uevent'
            try:
                for line in uevent.read_text(encoding='utf-8', errors='ignore').splitlines():
                    if line.startswith('DEVNAME='):
                        devname = line.split('=', 1)[1].strip()
                        if _DEVNAME_RE.fullmatch(devname):
                            candidates.append(Path('/dev/block') / devname)
                        break
            except OSError:
                pass
        for candidate in candidates:
            try:
                device = candidate.resolve(strict=True)
                if not str(device).startswith('/dev/block/') or _LOOP_DEVICE_RE.fullmatch(str(device)):
                    continue
                info = device.stat()
            except OSError:
                continue
            if stat.S_ISBLK(info.st_mode) and dev_id == f'{os.major(info.st_rdev)}:{os.minor(info.st_rdev)}':
                return device, info
        return None

    @staticmethod
    def _probe_stock_block(device: Path, fstype: str) -> int | None:
        backing_block_size = 0
        try:
            with device.open('rb', buffering=0) as stream:
                if fstype == 'erofs':
                    stream.seek(1024)
                    if stream.read(4) != struct.pack('<I', 0xE0F5E1E2):
                        return None
                elif fstype == 'ext4':
                    stream.seek(1080)
                    if stream.read(2) != struct.pack('<H', 0xEF53):
                        return None
                else:
                    return None
                try:
                    bsz_buf = bytearray(4)
                    fcntl.ioctl(stream.fileno(), 0x1268, bsz_buf, True)  # BLKSSZGET
                    backing_block_size = struct.unpack('<I', bsz_buf)[0]
                except OSError:
                    backing_block_size = 0
        except OSError:
            return None
        return backing_block_size

    @classmethod
    def _candidate_stock_mounts(cls, logical: Path, mountinfo_text: str):
        """Return underlying read-only ROM partition mounts for logical, deepest first.

        Overlay/tmpfs/per-directory mounts stacked on top of /system/fonts (such
        as Mountify, meta-overlayfs, Magic Mount or self-mount) are skipped so
        the untouched parent block partition (/ or /<partition>) is selected.
        """
        choices = []
        for index, line in enumerate(mountinfo_text.splitlines()):
            left, separator, right = line.partition(' - ')
            a, b = left.split(), right.split()
            if not separator or len(a) < 6 or len(b) < 3:
                continue
            fstype = b[0]
            if fstype not in _STOCK_FS_TYPES:
                continue
            if 'ro' not in a[5].split(',') or 'ro' not in b[2].split(','):
                continue
            mountpoint = Path(cls._unescape(a[4]))
            if not logical.is_relative_to(mountpoint) or mountpoint == logical:
                continue
            if len(mountpoint.parts) > 2 and mountpoint != logical.parent:
                continue
            choices.append((len(mountpoint.parts), -index, a, b, mountpoint))
        choices.sort(key=lambda item: (item[0], item[1]), reverse=True)
        return choices

    def _isolate(self):
        if self.libc is not None:
            return
        libc = ctypes.CDLL(None, use_errno=True)
        libc.mount.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_char_p,
                               ctypes.c_ulong, ctypes.c_void_p]
        libc.umount2.argtypes = [ctypes.c_char_p, ctypes.c_int]
        before = os.readlink('/proc/self/ns/mnt')
        if libc.unshare(0x00020000) != 0:
            raise OSError(ctypes.get_errno(), 'stock scan requires a private mount namespace')
        if before == os.readlink('/proc/self/ns/mnt'):
            raise StockViewIntegrityError('stock scan namespace did not change')
        if libc.mount(None, b'/', None, 16384 | (1 << 18), None) != 0:
            raise OSError(ctypes.get_errno(), 'cannot isolate stock scan mount propagation')
        self._ensure_base()
        self.libc = libc

    def _ensure_base(self) -> Path:
        if self.base is not None:
            return self.base
        parent = Path('/data/adb/ziyu/stock-readonly')
        parent.mkdir(parents=True, exist_ok=True, mode=0o700)
        if parent.is_symlink():
            raise StockViewIntegrityError('stock view parent must not be a link')
        self.base = Path(tempfile.mkdtemp(prefix=f'{os.getpid()}-', dir=parent))
        return self.base

    @staticmethod
    def _module_root() -> Path:
        return Path(os.environ.get('MODDIR', os.environ.get('MODULE_DIR', '/data/adb/modules/ziyu')))

    @classmethod
    def _nomount_redirection_absent(cls) -> bool:
        """Fail-closed proof that NoMount kernel inode redirection is inactive.

        Only when NoMount cannot intercept (st_dev, st_ino) reads in the kernel
        may StockReadonlyView fall back to mounting the verified read-only ROM
        block device directly inside its isolated private mount namespace.
        """
        module = cls._module_root()
        if (module / '.ziyu-state/nomount-rules.current').exists():
            return False
        try:
            boot_id = Path('/proc/sys/kernel/random/boot_id').read_text(encoding='utf-8').strip()
        except OSError:
            return False
        if not boot_id:
            return False
        backend_file = module / 'config/mount-backend.conf'
        try:
            if backend_file.is_symlink() or not backend_file.is_file():
                return False
            fields = {}
            for line in backend_file.read_text(encoding='utf-8', errors='ignore').splitlines():
                if '=' in line:
                    k, v = line.split('=', 1)
                    fields[k.strip()] = v.strip()
        except OSError:
            return False
        if fields.get('boot_id') != boot_id:
            return False
        active_backend = fields.get('active_backend', '')
        if active_backend not in ('self', 'external', 'manager', 'none'):
            return False
        if fields.get('active_self_backend') == 'nomount':
            return False
        provider_id = fields.get('provider_id', '')
        meta_engine = fields.get('meta_engine', '')
        if active_backend == 'external' and provider_id in ('nomount', 'finasu-nomount'):
            return False
        nm_usable = fields.get('nomount_kernel_usable', '')
        if nm_usable == '1':
            return False
        meta_link = Path(os.environ.get('ZIYU_META_DETECT_ROOT', '/data/adb')) / 'metamodule'
        meta_is_nomount = False
        if meta_link.exists() or meta_link.is_symlink():
            try:
                meta_dir = meta_link.resolve(strict=True)
                prop = meta_dir / 'module.prop'
                if prop.is_file() and not (meta_dir / 'disable').exists() and not (meta_dir / 'remove').exists():
                    for line in prop.read_text(encoding='utf-8', errors='ignore').splitlines():
                        if line.startswith('id='):
                            if line.split('=', 1)[1].strip().lower() in ('nomount', 'meta-nomount'):
                                meta_is_nomount = True
                            break
            except OSError:
                return False
        if meta_is_nomount or meta_engine in ('nomount', 'meta-nomount') or provider_id in ('nomount', 'finasu-nomount'):
            return nm_usable == '0' and fields.get('meta_ready') == '0'
        if meta_engine == 'hybrid-mount' or provider_id == 'hybrid-mount':
            return fields.get('meta_hybrid_mode') not in ('', 'vfs')
        if fields.get('root_manager') == 'FinaSU':
            return False
        return True

    @classmethod
    def _verify_direct_mount(cls, target: Path, fstype: str, info: os.stat_result) -> bool:
        expected_dev = f'{os.major(info.st_rdev)}:{os.minor(info.st_rdev)}'
        target_str = str(target)
        matched = False
        try:
            mountinfo = Path('/proc/self/mountinfo').read_text(encoding='utf-8', errors='ignore')
        except OSError:
            return False
        for line in mountinfo.splitlines():
            left, separator, right = line.partition(' - ')
            a, b = left.split(), right.split()
            if not separator or len(a) < 6 or len(b) < 3:
                continue
            mountpoint = cls._unescape(a[4])
            if mountpoint.startswith(target_str + '/'):
                return False
            if mountpoint == target_str:
                if (b[0] == fstype and a[2] == expected_dev
                        and 'ro' in a[5].split(',') and 'ro' in b[2].split(',')):
                    matched = True
                else:
                    return False
        return matched

    def _mount_direct_device(self, device: Path, target: Path, fstype: str,
                             info: os.stat_result, mount_data: bytes | None) -> bool:
        if not self._nomount_redirection_absent():
            return False
        if self.libc.mount(os.fsencode(device), os.fsencode(target), fstype.encode('ascii'), 1, mount_data) != 0:
            return False
        try:
            if target.stat().st_dev != info.st_rdev or not self._verify_direct_mount(target, fstype, info):
                self.libc.umount2(os.fsencode(target), 0)
                return False
        except OSError:
            self.libc.umount2(os.fsencode(target), 0)
            return False
        return True

    def pick(
        self,
        logical: Path,
        *,
        wanted_names: set[str] | frozenset[str] | None = None,
        target_subdir: str | None = None,
        metadata_only: bool = False,
    ) -> Path | None:
        """Accept only the current PID 1 read-only ROM block source."""
        logical = logical.resolve()
        candidates = self._candidate_stock_mounts(logical, Path('/proc/1/mountinfo').read_text())
        selected_mount = None
        for _, _, a, b, mountpoint in candidates:
            fstype = b[0]
            resolved = self._resolve_block_device(self._unescape(b[1]), a[2])
            if resolved is None:
                continue
            device, info = resolved
            backing_block_size = self._probe_stock_block(device, fstype)
            if backing_block_size is None:
                continue
            relative = Path(self._unescape(a[3]).lstrip('/')) / logical.relative_to(mountpoint)
            selected_mount = (fstype, device, info, backing_block_size, relative)
            break
        if selected_mount is None:
            return None
        fstype, device, info, backing_block_size, relative = selected_mount
        key = (str(device), fstype)
        if key not in self.views and key not in self.erofs_roots:
            self._isolate()
            target = self._ensure_base() / f'view-{len(self.owned)}'
            mount_data = b'noload' if fstype == 'ext4' else None
            record = {'target': target, 'fd': None, 'mounted': False, 'erofs_root': None}
            self.owned.append(record)
            target_created = False
            loop_error: Exception | None = None
            try:
                result = subprocess.run(['losetup', '-f', '-r', '-s', str(device)],
                                        capture_output=True, text=True, timeout=8)
                loop = result.stdout.strip()
                if result.returncode:
                    raise OSError('cannot create an owned read-only loop view: ' + result.stderr.strip())
                if not re.fullmatch(r'/dev/(?:block/)?loop[0-9]+', loop):
                    raise StockViewIntegrityError('cannot identify the created read-only loop view')
                loop_fd = os.open(loop, os.O_RDONLY | os.O_CLOEXEC)
                record['fd'] = loop_fd
                status = bytearray(232)
                fcntl.ioctl(loop_fd, 0x4C05, status, True)  # LOOP_GET_STATUS64
                flags = struct.unpack_from('<I', status, 52)[0]
                if not flags & 1 or struct.unpack_from('<Q', status, 16)[0] != info.st_rdev:
                    raise StockViewIntegrityError('loop backing device or read-only flag did not match')
                # Automatic cleanup also covers supervisor termination / hard crashes.
                struct.pack_into('<I', status, 52, flags | 4)
                fcntl.ioctl(loop_fd, 0x4C04, status)  # LOOP_SET_STATUS64
                if backing_block_size > 512:
                    try:
                        fcntl.ioctl(loop_fd, 0x4C09, backing_block_size)  # LOOP_SET_BLOCK_SIZE
                    except OSError:
                        pass
                # Create the mountpoint only after the owned loop is registered and
                # AUTOCLEAR is set. A failed losetup leaves no untracked directory.
                target.mkdir(mode=0o700)
                target_created = True
                if self.libc.mount(os.fsencode(loop), os.fsencode(target), fstype.encode('ascii'), 1, mount_data) != 0:
                    raise OSError(ctypes.get_errno(), 'cannot mount read-only stock view')
                record['mounted'] = True
                if target.stat().st_dev == info.st_rdev:
                    raise StockViewIntegrityError('stock view reused the redirected device')
                self.views[key] = target
            except (OSError, subprocess.SubprocessError) as error:
                loop_error = error
                if record['fd'] is not None:
                    try:
                        os.close(record['fd'])
                    finally:
                        record['fd'] = None
                if self._nomount_redirection_absent():
                    if not target_created:
                        target.mkdir(mode=0o700)
                        target_created = True
                    if self._mount_direct_device(device, target, fstype, info, mount_data):
                        record['mounted'] = True
                        self.views[key] = target
                        loop_error = None
                if loop_error is not None and fstype == 'erofs':
                    try:
                        from erofs_readonly_reader import ErofsBlockReader
                        reader = ErofsBlockReader(device)
                    except OSError as erofs_error:
                        loop_error = OSError(
                            getattr(loop_error, 'errno', None) or getattr(erofs_error, 'errno', None),
                            f'{loop_error}; userspace erofs reader failed: {erofs_error}',
                        )
                    else:
                        if not target_created:
                            target.mkdir(mode=0o700)
                            target_created = True
                        record['erofs_root'] = target
                        self.erofs_readers[key] = reader
                        self.erofs_roots[key] = target
                        loop_error = None
            if loop_error is not None:
                raise loop_error
        if key in self.erofs_roots:
            erofs_root = self.erofs_roots[key]
            reader = self.erofs_readers[key]
            target_rel = (relative / target_subdir) if target_subdir else relative
            if wanted_names is None and not metadata_only and target_subdir is None and len(target_rel.parts) < 2:
                raise OSError(errno.EIO, 'cannot materialize entire EROFS partition without scope')
            materialized = reader.materialize_directory(
                target_rel,
                erofs_root,
                wanted_names=wanted_names,
                metadata_only=metadata_only,
            )
            if materialized is None:
                return None
            selected = erofs_root / relative
            if not selected.resolve().is_relative_to(erofs_root.resolve()):
                raise StockViewIntegrityError('stock view directory escapes its verified filesystem')
            return selected if selected.is_dir() else None
        view_root = self.views[key]
        selected = view_root / relative
        # Parent links must not escape into the active redirected namespace.
        if not selected.resolve().is_relative_to(view_root.resolve()):
            raise StockViewIntegrityError('stock view directory escapes its verified filesystem')
        return selected if selected.is_dir() else None

    def close(self):
        failures = []
        for reader in list(self.erofs_readers.values()):
            try:
                reader.close()
            except OSError as error:
                failures.append(str(error))
        self.erofs_readers.clear()
        self.erofs_roots.clear()
        for record in reversed(self.owned):
            erofs_root = record.get('erofs_root')
            if erofs_root is not None:
                try:
                    if erofs_root.is_symlink() or self.base is None or erofs_root.parent != self.base:
                        raise StockViewIntegrityError(f'unsafe erofs stock root: {erofs_root}')
                    shutil.rmtree(erofs_root)
                except OSError as error:
                    if error.errno not in (errno.ENOENT,):
                        failures.append(str(error))
                continue
            target = record['target']
            if record['mounted'] and self.libc.umount2(os.fsencode(target), 0) != 0:
                failures.append(f'cannot release owned stock mount: {target}')
            if record['fd'] is not None:
                os.close(record['fd'])  # AUTOCLEAR releases only this owned loop.
            try:
                target.rmdir()
            except OSError as error:
                if error.errno not in (errno.ENOENT,):
                    failures.append(str(error))
        if self.base is not None:
            try:
                self.base.rmdir()
            except OSError as error:
                failures.append(str(error))
        if failures:
            raise StockViewIntegrityError('; '.join(failures))

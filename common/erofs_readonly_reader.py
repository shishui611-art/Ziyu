#!/usr/bin/env python3
"""Read-only userspace EROFS block device reader and selective materializer.

Used by StockReadonlyView only when kernel loop/direct mounts fail (e.g. loop
returns EIO on dm-verity EROFS while NoMount redirection is active). Reads the
verified read-only block device directly in userspace without invoking kernel
loop or mounting onto the VFS.
"""
from __future__ import annotations

import ctypes
import ctypes.util
import lzma
import os
from pathlib import Path
import posixpath
import stat
import struct
import tempfile
import zlib

from ziyu_limits import limit_bytes as _limit_bytes

EROFS_SUPER_OFFSET = 1024
EROFS_SUPER_SIZE = 128
EROFS_MAGIC_V1 = 0xE0F5E1E2
EROFS_ISLOTBITS = 5  # 32-byte inode slot unit
EROFS_NULL_ADDR = 0xFFFFFFFF

# feature_incompat bits
EROFS_FEATURE_INCOMPAT_ZERO_PADDING = 0x00000001
EROFS_FEATURE_INCOMPAT_COMPR_CFGS = 0x00000002
EROFS_FEATURE_INCOMPAT_CHUNKED_FILE = 0x00000004
EROFS_FEATURE_INCOMPAT_DEVICE_TABLE = 0x00000008
EROFS_FEATURE_INCOMPAT_ZTAILPACKING = 0x00000010
EROFS_FEATURE_INCOMPAT_FRAGMENTS = 0x00000020
EROFS_FEATURE_INCOMPAT_XATTR_PREFIXES = 0x00000040
_SUPPORTED_INCOMPAT = (
    EROFS_FEATURE_INCOMPAT_ZERO_PADDING
    | EROFS_FEATURE_INCOMPAT_COMPR_CFGS
    | EROFS_FEATURE_INCOMPAT_CHUNKED_FILE
    | EROFS_FEATURE_INCOMPAT_DEVICE_TABLE
    | EROFS_FEATURE_INCOMPAT_ZTAILPACKING
    | EROFS_FEATURE_INCOMPAT_FRAGMENTS
    | EROFS_FEATURE_INCOMPAT_XATTR_PREFIXES
)

# inode data layouts
EROFS_INODE_FLAT_PLAIN = 0
EROFS_INODE_COMPRESSED_FULL = 1
EROFS_INODE_FLAT_INLINE = 2
EROFS_INODE_COMPRESSED_COMPACT = 3
EROFS_INODE_CHUNK_BASED = 4

# chunkformat bits
EROFS_CHUNK_FORMAT_BLKBITS_MASK = 0x001F
EROFS_CHUNK_FORMAT_INDEXES = 0x0020

# compression algorithms
Z_EROFS_COMPRESSION_LZ4 = 0
Z_EROFS_COMPRESSION_LZMA = 1
Z_EROFS_COMPRESSION_DEFLATE = 2

# z_erofs_map_header advise flags
Z_EROFS_ADVISE_COMPACTED_2B = 0x0001
Z_EROFS_ADVISE_BIG_PCLUSTER_1 = 0x0002
Z_EROFS_ADVISE_BIG_PCLUSTER_2 = 0x0004
Z_EROFS_ADVISE_INLINE_PCLUSTER = 0x0008
Z_EROFS_ADVISE_INTERLACED_PCLUSTER = 0x0010
Z_EROFS_ADVISE_FRAGMENT_PCLUSTER = 0x0020

# z_erofs lcluster types
Z_EROFS_LCLUSTER_TYPE_PLAIN = 0
Z_EROFS_LCLUSTER_TYPE_HEAD1 = 1
Z_EROFS_LCLUSTER_TYPE_NONHEAD = 2
Z_EROFS_LCLUSTER_TYPE_HEAD2 = 3

Z_EROFS_LI_D0_CBLKCNT = 1 << 11

_MAX_SYMLINK_DEPTH = 16
_DEFAULT_MAX_FILE = max(128 * 1024 * 1024, _limit_bytes())
_DEFAULT_MAX_TOTAL = 512 * 1024 * 1024
_DEFAULT_MAX_ENTRIES = 4096

_LIBLZ4 = None
_LIBLZ4_TRIED = False


def _load_liblz4():
    global _LIBLZ4, _LIBLZ4_TRIED
    if _LIBLZ4_TRIED:
        return _LIBLZ4
    _LIBLZ4_TRIED = True
    candidates = ['/system/lib64/liblz4.so', '/system/lib/liblz4.so', '/vendor/lib64/liblz4.so']
    found = ctypes.util.find_library('lz4')
    if found:
        candidates.append(found)
    candidates.append('liblz4.so')
    for candidate in candidates:
        try:
            lib = ctypes.CDLL(candidate)
            fn = lib.LZ4_decompress_safe_partial
            fn.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_int, ctypes.c_int, ctypes.c_int]
            fn.restype = ctypes.c_int
            _LIBLZ4 = fn
            return _LIBLZ4
        except (OSError, AttributeError):
            continue
    return None


def _lz4_decompress_partial_py(src: bytes, target_size: int) -> bytes:
    """Pure Python LZ4 block decompressor matching LZ4_decompress_safe_partial."""
    if target_size <= 0:
        return b''
    dst = bytearray()
    pos = 0
    end = len(src)
    while pos < end and len(dst) < target_size:
        token = src[pos]
        pos += 1
        lit_len = token >> 4
        if lit_len == 15:
            while True:
                if pos >= end:
                    raise OSError('truncated EROFS LZ4 literal length')
                extra = src[pos]
                pos += 1
                lit_len += extra
                if extra != 255:
                    break
        if pos + lit_len > end:
            raise OSError('truncated EROFS LZ4 literal payload')
        if lit_len:
            take = min(lit_len, target_size - len(dst))
            dst.extend(src[pos:pos + take])
            pos += lit_len
        if len(dst) >= target_size or pos >= end:
            break
        if pos + 2 > end:
            raise OSError('truncated EROFS LZ4 match offset')
        offset = src[pos] | (src[pos + 1] << 8)
        pos += 2
        if offset <= 0 or offset > len(dst):
            raise OSError('invalid EROFS LZ4 match offset')
        match_len = (token & 0x0F) + 4
        if (token & 0x0F) == 15:
            while True:
                if pos >= end:
                    raise OSError('truncated EROFS LZ4 match length')
                extra = src[pos]
                pos += 1
                match_len += extra
                if extra != 255:
                    break
        need = min(match_len, target_size - len(dst))
        if need > 0:
            if offset >= need:
                start = len(dst) - offset
                dst.extend(dst[start:start + need])
            else:
                pattern = bytes(dst[-offset:])
                dst.extend((pattern * ((need // offset) + 1))[:need])
    if len(dst) < target_size:
        raise OSError(f'incomplete EROFS LZ4 output: expected {target_size}, got {len(dst)}')
    return bytes(dst[:target_size])


def _lz4_decompress_partial(src: bytes, target_size: int, dst_capacity: int) -> bytes:
    if target_size <= 0:
        return b''
    if not src:
        raise OSError('empty EROFS LZ4 pcluster')
    fn = _load_liblz4()
    if fn is not None:
        cap = max(target_size, dst_capacity)
        out = ctypes.create_string_buffer(cap)
        rc = fn(src, out, len(src), target_size, cap)
        if rc >= target_size:
            return out.raw[:target_size]
    return _lz4_decompress_partial_py(src, target_size)


def _align_up(value: int, alignment: int) -> int:
    return (value + alignment - 1) & ~(alignment - 1)


def _xattr_ibody_size(i_xattr_icount: int) -> int:
    if not i_xattr_icount:
        return 0
    return 12 + (i_xattr_icount - 1) * 4


def _decode_compacted_bits(lobits: int, data: bytes, bit_pos: int) -> tuple[int, int]:
    byte_pos = bit_pos // 8
    shift = bit_pos & 7
    chunk = data[byte_pos:byte_pos + 4]
    if len(chunk) < 4:
        chunk = chunk.ljust(4, b'\x00')
    val = int.from_bytes(chunk, 'little') >> shift
    lo = val & ((1 << lobits) - 1)
    ctype = (val >> lobits) & 3
    return lo, ctype


class _InodeInfo:
    __slots__ = (
        'nid', 'offset', 'size_bytes', 'version', 'datalayout',
        'xattr_size', 'mode', 'i_size', 'i_u',
    )

    def __init__(self, nid: int, offset: int, size_bytes: int, version: int,
                 datalayout: int, xattr_size: int, mode: int, i_size: int, i_u: int):
        self.nid = nid
        self.offset = offset
        self.size_bytes = size_bytes
        self.version = version
        self.datalayout = datalayout
        self.xattr_size = xattr_size
        self.mode = mode
        self.i_size = i_size
        self.i_u = i_u

    @property
    def is_dir(self) -> bool:
        return stat.S_ISDIR(self.mode)

    @property
    def is_reg(self) -> bool:
        return stat.S_ISREG(self.mode)

    @property
    def is_lnk(self) -> bool:
        return stat.S_ISLNK(self.mode)


class ErofsBlockReader:
    """Read-only userspace reader for a single EROFS block device or image."""

    def __init__(self, device: Path | str):
        self.device = Path(device)
        self._fd = os.open(self.device, os.O_RDONLY | getattr(os, 'O_CLOEXEC', 0))
        self._inodes: dict[int, _InodeInfo] = {}
        try:
            self._parse_superblock()
        except Exception:
            self.close()
            raise

    def close(self) -> None:
        fd = getattr(self, '_fd', None)
        if fd is not None:
            self._fd = None
            try:
                os.close(fd)
            except OSError:
                pass

    def __enter__(self) -> ErofsBlockReader:
        return self

    def __exit__(self, *_exc) -> None:
        self.close()

    def _pread(self, offset: int, length: int) -> bytes:
        if self._fd is None:
            raise OSError('EROFS reader is closed')
        if offset < 0 or length < 0:
            raise OSError('invalid EROFS read offset or length')
        if length == 0:
            return b''
        chunks = []
        remaining = length
        cursor = offset
        while remaining > 0:
            part = os.pread(self._fd, remaining, cursor)
            if not part:
                raise OSError(f'unexpected EOF reading EROFS at offset {cursor}')
            chunks.append(part)
            cursor += len(part)
            remaining -= len(part)
        return b''.join(chunks)

    def _parse_superblock(self) -> None:
        sb = self._pread(EROFS_SUPER_OFFSET, EROFS_SUPER_SIZE)
        magic, _checksum, _compat, blkszbits, sb_extslots, root_nid = struct.unpack_from('<IIIBBH', sb, 0)
        if magic != EROFS_MAGIC_V1:
            raise OSError('invalid EROFS superblock magic')
        if not 9 <= blkszbits <= 16:
            raise OSError(f'invalid EROFS blkszbits: {blkszbits}')
        self.blkszbits = blkszbits
        self.block_size = 1 << blkszbits
        self.sb_extslots = sb_extslots
        self.root_nid = root_nid
        self.blocks, self.meta_blkaddr, _xattr_blkaddr = struct.unpack_from('<III', sb, 0x24)
        self.feature_incompat, self.available_compr_algs, extra_devices, _devt_off, dirblkbits = struct.unpack_from(
            '<IHHHB', sb, 0x50
        )
        if self.feature_incompat & ~_SUPPORTED_INCOMPAT:
            raise OSError(f'unsupported EROFS incompat features: 0x{self.feature_incompat:x}')
        if extra_devices != 0:
            raise OSError(f'unsupported EROFS extra devices: {extra_devices}')
        self.dirblkbits = dirblkbits if dirblkbits else blkszbits
        if self.dirblkbits < blkszbits or self.dirblkbits > 16:
            raise OSError(f'invalid EROFS dirblkbits: {self.dirblkbits}')
        self.packed_nid = struct.unpack_from('<Q', sb, 0x60)[0]
        self.zero_padding = bool(self.feature_incompat & EROFS_FEATURE_INCOMPAT_ZERO_PADDING)
        self.lzma_dict_size = 64 * 1024
        self.deflate_windowbits = 15
        if self.feature_incompat & EROFS_FEATURE_INCOMPAT_COMPR_CFGS:
            self._parse_compr_cfgs()

    def _parse_compr_cfgs(self) -> None:
        cursor = EROFS_SUPER_OFFSET + EROFS_SUPER_SIZE + self.sb_extslots * 16
        for alg in range(16):
            if not (self.available_compr_algs & (1 << alg)):
                continue
            cfg_size = struct.unpack('<H', self._pread(cursor, 2))[0]
            cursor += 2
            if cfg_size > 4096:
                raise OSError('EROFS compression config too large')
            body = self._pread(cursor, cfg_size)
            cursor += cfg_size
            if alg == Z_EROFS_COMPRESSION_LZMA and len(body) >= 4:
                self.lzma_dict_size = struct.unpack_from('<I', body, 0)[0] or self.lzma_dict_size
            elif alg == Z_EROFS_COMPRESSION_DEFLATE and len(body) >= 1:
                wbits = body[0]
                if 8 <= wbits <= 15:
                    self.deflate_windowbits = wbits

    def _nid_offset(self, nid: int) -> int:
        return (self.meta_blkaddr << self.blkszbits) + (nid << EROFS_ISLOTBITS)

    def _read_inode(self, nid: int) -> _InodeInfo:
        cached = self._inodes.get(nid)
        if cached is not None:
            return cached
        offset = self._nid_offset(nid)
        head = self._pread(offset, 32)
        i_format, i_xattr_icount, i_mode = struct.unpack_from('<HHH', head, 0)
        version = i_format & 1
        datalayout = (i_format >> 1) & 0x7
        if version == 0:
            inode_size = 32
            i_size = struct.unpack_from('<I', head, 8)[0]
            i_u = struct.unpack_from('<I', head, 16)[0]
        else:
            inode_size = 64
            ext = head + self._pread(offset + 32, 32)
            i_size = struct.unpack_from('<Q', ext, 8)[0]
            i_u = struct.unpack_from('<I', ext, 16)[0]
        info = _InodeInfo(
            nid=nid,
            offset=offset,
            size_bytes=inode_size,
            version=version,
            datalayout=datalayout,
            xattr_size=_xattr_ibody_size(i_xattr_icount),
            mode=i_mode,
            i_size=i_size,
            i_u=i_u,
        )
        self._inodes[nid] = info
        return info

    def _read_blocks_raw(self, blkaddr: int, length: int) -> bytes:
        if blkaddr == EROFS_NULL_ADDR:
            return b'\x00' * length
        return self._pread(blkaddr << self.blkszbits, length)

    def _iter_plain_chunks(self, inode: _InodeInfo):
        if inode.i_size == 0:
            return
        if inode.datalayout == EROFS_INODE_FLAT_PLAIN:
            yield self._read_blocks_raw(inode.i_u, inode.i_size)
            return
        if inode.datalayout == EROFS_INODE_FLAT_INLINE:
            full_bytes = (inode.i_size // self.block_size) * self.block_size
            tail_bytes = inode.i_size - full_bytes
            if full_bytes:
                yield self._read_blocks_raw(inode.i_u, full_bytes)
            if tail_bytes:
                tail_off = inode.offset + inode.size_bytes + inode.xattr_size
                yield self._pread(tail_off, tail_bytes)
            return
        if inode.datalayout == EROFS_INODE_CHUNK_BASED:
            chunkbits = self.blkszbits + (inode.i_u & EROFS_CHUNK_FORMAT_BLKBITS_MASK)
            if chunkbits > 31:
                raise OSError(f'invalid EROFS chunkbits: {chunkbits}')
            chunk_size = 1 << chunkbits
            count = (inode.i_size + chunk_size - 1) // chunk_size
            table_off = _align_up(inode.offset + inode.size_bytes + inode.xattr_size, 8)
            indexed = bool(inode.i_u & EROFS_CHUNK_FORMAT_INDEXES)
            entry_size = 8 if indexed else 4
            table = self._pread(table_off, count * entry_size)
            remaining = inode.i_size
            for idx in range(count):
                take = min(chunk_size, remaining)
                if indexed:
                    _advise, device_id, blkaddr = struct.unpack_from('<HHI', table, idx * 8)
                    if device_id != 0:
                        raise OSError(f'unsupported EROFS chunk device_id: {device_id}')
                else:
                    blkaddr = struct.unpack_from('<I', table, idx * 4)[0]
                yield self._read_blocks_raw(blkaddr, take)
                remaining -= take
            return
        raise OSError(f'unsupported plain EROFS datalayout: {inode.datalayout}')

    def _decompress_pcluster(self, alg: int, raw: bytes, out_len: int) -> bytes:
        if out_len <= 0:
            return b''
        buf = raw
        if self.zero_padding:
            idx = 0
            limit = len(buf)
            while idx < limit and buf[idx] == 0:
                idx += 1
            if idx:
                buf = buf[idx:]
        if alg == Z_EROFS_COMPRESSION_LZ4:
            return _lz4_decompress_partial(buf, out_len, max(out_len, self.block_size))
        if alg == Z_EROFS_COMPRESSION_LZMA:
            if not buf:
                raise OSError('empty EROFS LZMA pcluster')
            props = (~buf[0]) & 0xFF
            if props >= 225:
                raise OSError(f'invalid EROFS LZMA properties: {props}')
            lc = props % 9
            rem = props // 9
            lp = rem % 5
            pb = rem // 5
            try:
                dec = lzma.LZMADecompressor(
                    format=lzma.FORMAT_RAW,
                    filters=[{
                        'id': lzma.FILTER_LZMA1,
                        'lc': lc,
                        'lp': lp,
                        'pb': pb,
                        'dict_size': self.lzma_dict_size,
                    }],
                )
                out = dec.decompress(buf[1:], max_length=out_len)
            except lzma.LZMAError as error:
                raise OSError(f'EROFS LZMA decompression failed: {error}') from error
            if len(out) < out_len:
                raise OSError(f'incomplete EROFS LZMA output: expected {out_len}, got {len(out)}')
            return out[:out_len]
        if alg == Z_EROFS_COMPRESSION_DEFLATE:
            if not buf:
                raise OSError('empty EROFS DEFLATE pcluster')
            try:
                dec = zlib.decompressobj(-self.deflate_windowbits)
                out = dec.decompress(buf, out_len)
                if len(out) < out_len:
                    out += dec.flush(out_len - len(out))
            except zlib.error as error:
                raise OSError(f'EROFS DEFLATE decompression failed: {error}') from error
            if len(out) < out_len:
                raise OSError(f'incomplete EROFS DEFLATE output: expected {out_len}, got {len(out)}')
            return out[:out_len]
        raise OSError(f'unsupported EROFS compression algorithm: {alg}')

    def _read_packed_slice(self, offset: int, length: int) -> bytes:
        if length == 0:
            return b''
        if not self.packed_nid:
            raise OSError('EROFS fragment requested without packed_nid')
        packed = self._read_inode(self.packed_nid)
        return self._read_inode_slice(packed, offset, length)

    def _decode_full_lclusters(self, ebase: int, total_lcn: int, lclusterbits: int,
                               big_pcluster: bool) -> tuple[list[tuple[int, int, int, int]], int]:
        raw = self._pread(ebase, total_lcn * 8)
        lomask = (1 << lclusterbits) - 1
        entries = []
        for lcn in range(total_lcn):
            di_advise, di_clusterofs, di_u = struct.unpack_from('<HHI', raw, lcn * 8)
            ctype = di_advise & 3
            if ctype == Z_EROFS_LCLUSTER_TYPE_NONHEAD:
                delta0 = di_u & 0xFFFF
                cblkcnt = (delta0 & ~Z_EROFS_LI_D0_CBLKCNT) if (big_pcluster and (delta0 & Z_EROFS_LI_D0_CBLKCNT)) else 0
                entries.append((ctype, 0, EROFS_NULL_ADDR, cblkcnt))
            else:
                entries.append((ctype, di_clusterofs & lomask, di_u, 1))
        return entries, ebase + total_lcn * 8

    def _decode_compact_lclusters(self, ebase: int, total_lcn: int, lclusterbits: int,
                                  compacted_2b: bool, big_pcluster: bool) -> tuple[list[tuple[int, int, int, int]], int]:
        if lclusterbits > 14:
            raise OSError(f'unsupported compacted lclusterbits: {lclusterbits}')
        if compacted_2b and lclusterbits <= 12:
            initial = (32 - (ebase % 32)) // 4
            if initial == 8:
                initial = 0
            if initial > total_lcn:
                initial = 0
                mid_2b = 0
            else:
                mid_2b = ((total_lcn - initial) // 16) * 16
        else:
            initial = 0
            mid_2b = 0
        tail_4b = total_lcn - initial - mid_2b

        sections = []
        cursor = ebase
        if initial:
            byte_len = (initial // 2) * 8
            sections.append((initial, 2, 2, 16, self._pread(cursor, byte_len)))
            cursor += byte_len
        if mid_2b:
            byte_len = (mid_2b // 16) * 32
            sections.append((mid_2b, 1, 16, 14, self._pread(cursor, byte_len)))
            cursor += byte_len
        if tail_4b:
            byte_len = ((tail_4b + 1) // 2) * 8
            sections.append((tail_4b, 2, 2, 16, self._pread(cursor, byte_len)))
            cursor += byte_len

        entries: list[tuple[int, int, int, int]] = []
        lobits = max(lclusterbits, 12)
        lomask = (1 << lclusterbits) - 1
        for count, amort_shift, vcnt, encodebits, data in sections:
            pack_bytes = vcnt << amort_shift
            processed = 0
            pack_idx = 0
            while processed < count:
                pack = data[pack_idx * pack_bytes:(pack_idx + 1) * pack_bytes]
                startblk_lo = struct.unpack_from('<I', pack, pack_bytes - 4)[0]
                limit = min(vcnt, count - processed)
                raw_items = [_decode_compacted_bits(lobits, pack, idx * encodebits) for idx in range(limit)]
                for idx, (lo, ctype) in enumerate(raw_items):
                    if ctype == Z_EROFS_LCLUSTER_TYPE_NONHEAD:
                        cblkcnt = (lo & ~Z_EROFS_LI_D0_CBLKCNT) if (big_pcluster and (lo & Z_EROFS_LI_D0_CBLKCNT)) else 0
                        entries.append((ctype, 0, EROFS_NULL_ADDR, cblkcnt))
                    else:
                        if not big_pcluster:
                            nblk = 1
                            j = idx
                            while j > 0:
                                j -= 1
                                prev_lo, prev_type = raw_items[j]
                                if prev_type == Z_EROFS_LCLUSTER_TYPE_NONHEAD:
                                    j -= prev_lo
                                if j >= 0:
                                    nblk += 1
                        else:
                            nblk = 0
                            j = idx
                            while j > 0:
                                j -= 1
                                prev_lo, prev_type = raw_items[j]
                                if prev_type == Z_EROFS_LCLUSTER_TYPE_NONHEAD:
                                    if prev_lo & Z_EROFS_LI_D0_CBLKCNT:
                                        j -= 1
                                        nblk += prev_lo & ~Z_EROFS_LI_D0_CBLKCNT
                                        continue
                                    if prev_lo <= 1:
                                        raise OSError('corrupt EROFS big_pcluster delta0')
                                    j -= prev_lo - 2
                                    continue
                                nblk += 1
                        blkaddr = (startblk_lo + nblk) & 0xFFFFFFFF
                        entries.append((ctype, lo & lomask, blkaddr, 1))
                processed += limit
                pack_idx += 1
        return entries, cursor

    def _iter_compressed_chunks(self, inode: _InodeInfo):
        if inode.i_size == 0:
            return
        hdr_off = _align_up(inode.offset + inode.size_bytes + inode.xattr_size, 8)
        hdr_bytes = self._pread(hdr_off, 8)
        if hdr_bytes[7] & 0x80:
            frag_off = struct.unpack_from('<Q', hdr_bytes, 0)[0] ^ (1 << 63)
            yield self._read_packed_slice(frag_off, inode.i_size)
            return
        h_frag_or_idata, h_advise, h_algtype, h_clusterbits = struct.unpack_from('<IHBB', hdr_bytes, 0)
        h_idata_size = (h_frag_or_idata >> 16) & 0xFFFF
        h_fragmentoff = h_frag_or_idata

        lclusterbits = self.blkszbits + (h_clusterbits & 0x07)
        if lclusterbits > 16:
            raise OSError(f'invalid EROFS lclusterbits: {lclusterbits}')
        lcluster_size = 1 << lclusterbits
        total_lcn = (inode.i_size + lcluster_size - 1) // lcluster_size
        ebase = hdr_off + 8
        alg0 = h_algtype & 0x0F
        alg1 = (h_algtype >> 4) & 0x0F
        big_pcluster = bool(h_advise & (Z_EROFS_ADVISE_BIG_PCLUSTER_1 | Z_EROFS_ADVISE_BIG_PCLUSTER_2))

        if inode.datalayout == EROFS_INODE_COMPRESSED_FULL:
            entries, inline_off = self._decode_full_lclusters(ebase, total_lcn, lclusterbits, big_pcluster)
        elif inode.datalayout == EROFS_INODE_COMPRESSED_COMPACT:
            entries, inline_off = self._decode_compact_lclusters(
                ebase, total_lcn, lclusterbits,
                bool(h_advise & Z_EROFS_ADVISE_COMPACTED_2B),
                bool(h_advise & Z_EROFS_ADVISE_BIG_PCLUSTER_1),
            )
        else:
            raise OSError(f'unexpected compressed datalayout: {inode.datalayout}')

        extents = []
        for lcn, (ctype, clusterofs, blkaddr, _cblkcnt) in enumerate(entries):
            if ctype == Z_EROFS_LCLUSTER_TYPE_NONHEAD:
                continue
            start_la = (lcn << lclusterbits) + clusterofs
            cblkcnt = 1
            head_big = (
                (ctype == Z_EROFS_LCLUSTER_TYPE_HEAD1 and (h_advise & Z_EROFS_ADVISE_BIG_PCLUSTER_1))
                or (ctype == Z_EROFS_LCLUSTER_TYPE_HEAD2 and (h_advise & Z_EROFS_ADVISE_BIG_PCLUSTER_2))
            )
            if head_big and lcn + 1 < total_lcn and entries[lcn + 1][0] == Z_EROFS_LCLUSTER_TYPE_NONHEAD:
                next_cblkcnt = entries[lcn + 1][3]
                if next_cblkcnt:
                    cblkcnt = next_cblkcnt
            extents.append((start_la, ctype, clusterofs, blkaddr, cblkcnt))

        if not extents:
            raise OSError('EROFS compressed inode contains no head lcluster')

        interlaced = bool(h_advise & Z_EROFS_ADVISE_INTERLACED_PCLUSTER)
        inline_pcluster = bool(h_advise & Z_EROFS_ADVISE_INLINE_PCLUSTER) and h_idata_size > 0
        fragment_pcluster = bool(h_advise & Z_EROFS_ADVISE_FRAGMENT_PCLUSTER)

        for idx, (start_la, ctype, clusterofs, blkaddr, cblkcnt) in enumerate(extents):
            is_last = idx == len(extents) - 1
            end_la = inode.i_size if is_last else extents[idx + 1][0]
            out_len = end_la - start_la
            if out_len <= 0:
                continue
            if is_last and inline_pcluster:
                raw = self._pread(inline_off, h_idata_size)
                if ctype == Z_EROFS_LCLUSTER_TYPE_PLAIN:
                    if len(raw) < out_len:
                        raise OSError('truncated EROFS inline plain pcluster')
                    yield raw[:out_len]
                else:
                    alg = alg0 if ctype == Z_EROFS_LCLUSTER_TYPE_HEAD1 else alg1
                    yield self._decompress_pcluster(alg, raw, out_len)
                continue
            if is_last and fragment_pcluster:
                if inode.datalayout == EROFS_INODE_COMPRESSED_FULL:
                    frag_off = h_fragmentoff | (blkaddr << 32)
                else:
                    frag_off = h_fragmentoff
                yield self._read_packed_slice(frag_off, out_len)
                continue
            raw = self._read_blocks_raw(blkaddr, cblkcnt * self.block_size)
            if ctype == Z_EROFS_LCLUSTER_TYPE_PLAIN:
                if interlaced and len(raw) == self.block_size and out_len <= self.block_size:
                    first = min(out_len, self.block_size - clusterofs)
                    if out_len == first:
                        yield raw[clusterofs:clusterofs + first]
                    else:
                        yield raw[clusterofs:clusterofs + first] + raw[:out_len - first]
                else:
                    yield raw[:out_len]
            else:
                alg = alg0 if ctype == Z_EROFS_LCLUSTER_TYPE_HEAD1 else alg1
                yield self._decompress_pcluster(alg, raw, out_len)

    def _iter_inode_chunks(self, inode: _InodeInfo):
        if inode.datalayout in (EROFS_INODE_FLAT_PLAIN, EROFS_INODE_FLAT_INLINE, EROFS_INODE_CHUNK_BASED):
            return self._iter_plain_chunks(inode)
        if inode.datalayout in (EROFS_INODE_COMPRESSED_FULL, EROFS_INODE_COMPRESSED_COMPACT):
            return self._iter_compressed_chunks(inode)
        raise OSError(f'unsupported EROFS inode datalayout: {inode.datalayout}')

    def _read_inode_slice(self, inode: _InodeInfo, offset: int, length: int) -> bytes:
        if offset < 0 or length < 0 or offset + length > inode.i_size:
            raise OSError('EROFS slice read out of bounds')
        if length == 0:
            return b''
        out = bytearray()
        cursor = 0
        target_end = offset + length
        for chunk in self._iter_inode_chunks(inode):
            chunk_end = cursor + len(chunk)
            if chunk_end > offset and cursor < target_end:
                start = max(0, offset - cursor)
                stop = min(len(chunk), target_end - cursor)
                out.extend(chunk[start:stop])
            cursor = chunk_end
            if cursor >= target_end:
                break
        if len(out) != length:
            raise OSError('incomplete EROFS slice read')
        return bytes(out)

    def _read_inode_bytes(self, inode: _InodeInfo, max_bytes: int = _DEFAULT_MAX_FILE) -> bytes:
        if inode.i_size > max_bytes:
            raise OSError(f'EROFS file exceeds size limit: {inode.i_size}')
        parts = list(self._iter_inode_chunks(inode))
        data = b''.join(parts)
        if len(data) != inode.i_size:
            raise OSError(f'EROFS file size mismatch: expected {inode.i_size}, got {len(data)}')
        return data

    def _list_dir(self, inode: _InodeInfo) -> list[tuple[str, int, int]]:
        if not inode.is_dir:
            raise OSError('EROFS inode is not a directory')
        if inode.i_size == 0:
            return []
        dir_block = 1 << self.dirblkbits
        entries: list[tuple[str, int, int]] = []
        raw_dir = self._read_inode_bytes(inode, max_bytes=16 * 1024 * 1024)
        for block_start in range(0, len(raw_dir), dir_block):
            block = raw_dir[block_start:block_start + dir_block]
            if len(block) < 12:
                break
            first_nid, first_nameoff, _ft, _res = struct.unpack_from('<QHBB', block, 0)
            if first_nameoff < 12 or first_nameoff % 12 != 0 or first_nameoff > len(block):
                raise OSError('corrupt EROFS directory block')
            count = first_nameoff // 12
            dirents = [struct.unpack_from('<QHBB', block, idx * 12) for idx in range(count)]
            for idx, (child_nid, nameoff, file_type, _reserved) in enumerate(dirents):
                if nameoff < first_nameoff or nameoff > len(block):
                    raise OSError('corrupt EROFS dirent nameoff')
                end_off = dirents[idx + 1][1] if idx + 1 < count else len(block)
                if end_off < nameoff or end_off > len(block):
                    raise OSError('corrupt EROFS dirent span')
                raw_name = block[nameoff:end_off].split(b'\x00', 1)[0]
                if not raw_name:
                    continue
                name = raw_name.decode('utf-8', errors='surrogateescape')
                if name in ('.', '..'):
                    continue
                if '/' in name or '\x00' in name:
                    raise OSError('invalid EROFS entry name')
                entries.append((name, child_nid, file_type))
        return entries

    def _read_symlink(self, inode: _InodeInfo) -> str:
        raw = self._read_inode_bytes(inode, max_bytes=65536)
        target = raw.decode('utf-8', errors='surrogateescape').rstrip('\x00')
        if not target or '\x00' in target:
            raise OSError('invalid EROFS symlink target')
        return target

    @staticmethod
    def _normalize_rel(relative: Path | str) -> str:
        text = str(relative).replace('\\', '/').strip('/')
        if not text or text == '.':
            return ''
        parts = [p for p in text.split('/') if p and p != '.']
        if any(p == '..' for p in parts) or any('\x00' in p for p in parts):
            raise OSError(f'invalid EROFS relative path: {relative}')
        return '/'.join(parts)

    def _resolve_internal_link(self, current_dir: str, target: str) -> str | None:
        if target.startswith('/'):
            candidate = posixpath.normpath(target)
        else:
            base = '/' + current_dir if current_dir else '/'
            candidate = posixpath.normpath(posixpath.join(base, target))
        if candidate == '..' or candidate.startswith('/..'):
            return None
        return candidate.lstrip('/')

    def resolve_path(self, relative: Path | str, *, follow_final: bool = False) -> tuple[_InodeInfo, str] | None:
        rel = self._normalize_rel(relative)
        if not rel:
            return self._read_inode(self.root_nid), ''
        parts = rel.split('/')
        depth = 0
        idx = 0
        current = self._read_inode(self.root_nid)
        traversed: list[str] = []
        while idx < len(parts):
            if not current.is_dir:
                return None
            part = parts[idx]
            matched_nid = None
            for name, child_nid, _ft in self._list_dir(current):
                if name == part:
                    matched_nid = child_nid
                    break
            if matched_nid is None:
                return None
            child = self._read_inode(matched_nid)
            is_last = idx == len(parts) - 1
            if child.is_lnk and (not is_last or follow_final):
                depth += 1
                if depth > _MAX_SYMLINK_DEPTH:
                    raise OSError('EROFS symlink depth exceeded')
                target = self._read_symlink(child)
                resolved_rel = self._resolve_internal_link('/'.join(traversed), target)
                if resolved_rel is None:
                    return None
                tail = parts[idx + 1:]
                parts = ([p for p in resolved_rel.split('/') if p] + tail)
                if not parts:
                    return self._read_inode(self.root_nid), ''
                current = self._read_inode(self.root_nid)
                traversed = []
                idx = 0
                continue
            traversed.append(part)
            current = child
            idx += 1
        return current, '/'.join(traversed)

    def _write_inode_file(self, inode: _InodeInfo, destination: Path, *, max_file_bytes: int) -> int:
        if inode.i_size > max_file_bytes:
            raise OSError(f'EROFS file exceeds limit ({inode.i_size} > {max_file_bytes})')
        destination.parent.mkdir(parents=True, exist_ok=True)
        fd, temp_name = tempfile.mkstemp(prefix='.erofs-', dir=destination.parent)
        temp_path = Path(temp_name)
        written = 0
        try:
            with os.fdopen(fd, 'wb') as out:
                for chunk in self._iter_inode_chunks(inode):
                    written += len(chunk)
                    if written > max_file_bytes:
                        raise OSError(f'EROFS extracted size exceeds limit ({max_file_bytes})')
                    out.write(chunk)
                out.flush()
            if written != inode.i_size:
                raise OSError(f'EROFS extracted size mismatch: expected {inode.i_size}, got {written}')
            temp_path.chmod(0o444)
            os.replace(temp_path, destination)
            return written
        finally:
            temp_path.unlink(missing_ok=True)

    def materialize_directory(
        self,
        rel_dir: Path | str,
        dest_root: Path,
        *,
        wanted_names: set[str] | frozenset[str] | None = None,
        metadata_only: bool = False,
        max_file_bytes: int = _DEFAULT_MAX_FILE,
        max_total_bytes: int = _DEFAULT_MAX_TOTAL,
        max_entries: int = _DEFAULT_MAX_ENTRIES,
    ) -> Path | None:
        norm_rel = self._normalize_rel(rel_dir)
        resolved = self.resolve_path(norm_rel, follow_final=True)
        if resolved is None:
            return None
        dir_inode, resolved_rel = resolved
        if not dir_inode.is_dir:
            return None

        dest_root_resolved = dest_root.resolve()
        target_dir = dest_root / resolved_rel if resolved_rel else dest_root
        target_dir.mkdir(parents=True, exist_ok=True)
        if not target_dir.resolve().is_relative_to(dest_root_resolved):
            raise OSError('EROFS destination directory escapes root')
        if norm_rel and norm_rel != resolved_rel:
            alias_dir = dest_root / norm_rel
            if not alias_dir.exists() and not alias_dir.is_symlink():
                alias_dir.parent.mkdir(parents=True, exist_ok=True)
                os.symlink(os.path.relpath(target_dir, alias_dir.parent), alias_dir)

        entries = self._list_dir(dir_inode)
        if len(entries) > max_entries:
            raise OSError(f'EROFS directory entry limit exceeded: {len(entries)}')

        if wanted_names is not None and len(wanted_names) == 0 and not metadata_only:
            return target_dir

        wanted_set = set(wanted_names) if wanted_names is not None else None
        total_written = 0
        seen_links: set[str] = set()

        def _materialize_entry(cur_rel_dir: str, name: str, child_nid: int, depth: int) -> None:
            nonlocal total_written
            rel_item = f'{cur_rel_dir}/{name}' if cur_rel_dir else name
            dst = dest_root / rel_item
            dst.parent.mkdir(parents=True, exist_ok=True)
            if not dst.parent.resolve().is_relative_to(dest_root_resolved):
                raise OSError('EROFS materialized path escapes root')
            if dst.is_symlink() or dst.exists():
                if metadata_only or dst.is_symlink() or dst.stat().st_size > 0:
                    return
            child = self._read_inode(child_nid)
            if child.is_lnk:
                target = self._read_symlink(child)
                if not dst.is_symlink():
                    if dst.exists():
                        dst.unlink()
                    os.symlink(target, dst)
                if not metadata_only and wanted_set is not None and depth < _MAX_SYMLINK_DEPTH:
                    next_rel = self._resolve_internal_link(cur_rel_dir, target)
                    if next_rel and next_rel not in seen_links:
                        seen_links.add(next_rel)
                        linked = self.resolve_path(next_rel, follow_final=False)
                        if linked is not None:
                            linked_inode, actual_rel = linked
                            parent_rel, _, leaf = actual_rel.rpartition('/')
                            if leaf:
                                _materialize_entry(parent_rel, leaf, linked_inode.nid, depth + 1)
                return
            if child.is_reg:
                if metadata_only:
                    if not dst.exists() and not dst.is_symlink():
                        fd, tmp = tempfile.mkstemp(prefix='.erofs-meta-', dir=dst.parent)
                        os.close(fd)
                        Path(tmp).chmod(0o444)
                        os.replace(tmp, dst)
                    return
                if total_written + child.i_size > max_total_bytes:
                    raise OSError('EROFS materialization byte budget exceeded')
                total_written += self._write_inode_file(child, dst, max_file_bytes=max_file_bytes)
                return
            if child.is_dir and wanted_set is None:
                sub = dest_root / rel_item
                sub.mkdir(parents=True, exist_ok=True)

        for name, child_nid, _ft in entries:
            if wanted_set is not None and name not in wanted_set:
                continue
            _materialize_entry(resolved_rel, name, child_nid, 0)

        return target_dir

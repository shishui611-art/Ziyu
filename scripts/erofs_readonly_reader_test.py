"""Unit tests for userspace EROFS block reader and StockReadonlyView fallback."""
from __future__ import annotations

import errno
import lzma
import os
from pathlib import Path
import stat
import struct
import sys
import tempfile
import unittest
from unittest.mock import patch
import zlib

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'common'))

import erofs_readonly_reader as erofs
import font_inventory as inventory
import stock_font_snapshot as snapshot
from stock_readonly_view import StockReadonlyView


def _lz4_literal_block(payload: bytes) -> bytes:
    """Encode payload as a valid uncompressed LZ4 block (literal-only)."""
    if not payload:
        return b''
    n = len(payload)
    if n < 15:
        return bytes([n << 4]) + payload
    out = bytearray([0xF0])
    rem = n - 15
    while rem >= 255:
        out.append(255)
        rem -= 255
    out.append(rem)
    out.extend(payload)
    return bytes(out)


def _encode_compacted_pack(entries: list[tuple[int, int]], startblk_lo: int, lobits: int,
                           vcnt: int, pack_bytes: int, encodebits: int) -> bytes:
    val = 0
    for idx, (lo, ctype) in enumerate(entries):
        item = (lo & ((1 << lobits) - 1)) | ((ctype & 3) << lobits)
        val |= item << (idx * encodebits)
    data_bytes = pack_bytes - 4
    return val.to_bytes(data_bytes, 'little') + struct.pack('<I', startblk_lo)


class _ErofsImageBuilder:
    def __init__(self, block_size: int = 4096, feature_incompat: int = 0, compr_algs: int = 0):
        self.block_size = block_size
        self.blkszbits = (block_size - 1).bit_length()
        self.feature_incompat = feature_incompat
        self.compr_algs = compr_algs
        self.data_blocks: list[bytes] = []
        self.meta_buf = bytearray(block_size * 4)
        self.meta_cursor = 0
        self.packed_nid = 0
        self.root_nid = 0
        self.compr_cfgs = b''

    def alloc_block(self, content: bytes) -> int:
        assert len(content) <= self.block_size
        blk = 4 + len(self.data_blocks)  # block 0: sb/compr, blocks 1..3+: meta; wait: reserve 1..4 for meta
        padded = content.ljust(self.block_size, b'\x00')
        self.data_blocks.append(padded)
        return blk

    def alloc_blocks(self, content: bytes) -> int:
        first_blk = 4 + len(self.data_blocks)
        for off in range(0, len(content), self.block_size):
            chunk = content[off:off + self.block_size].ljust(self.block_size, b'\x00')
            self.data_blocks.append(chunk)
        return first_blk

    def alloc_inode_slot(self, size: int) -> tuple[int, int]:
        aligned = (self.meta_cursor + 31) & ~31
        nid = aligned // 32
        self.meta_cursor = aligned + size
        if self.meta_cursor > len(self.meta_buf):
            self.meta_buf.extend(b'\x00' * self.block_size)
        return nid, aligned

    def put_compact_inode(self, mode: int, size: int, datalayout: int, i_u: int = 0,
                          xattr_icount: int = 0, tail_or_meta: bytes = b'', align_meta: int = 1) -> int:
        xattr_sz = 0 if xattr_icount == 0 else 12 + (xattr_icount - 1) * 4
        # Reserve full slot space before allocating anything else
        aligned = (self.meta_cursor + 31) & ~31
        nid = aligned // 32
        base_end = aligned + 32 + xattr_sz
        if align_meta > 1:
            meta_start = (base_end + align_meta - 1) & ~(align_meta - 1)
        else:
            meta_start = base_end
        end = meta_start + len(tail_or_meta)
        while end > len(self.meta_buf):
            self.meta_buf.extend(b'\x00' * self.block_size)
        i_format = (datalayout << 1) | 0
        struct.pack_into('<HHHHI I I', self.meta_buf, aligned,
                         i_format, xattr_icount, mode, 1, size, 0, i_u)
        if tail_or_meta:
            self.meta_buf[meta_start:meta_start + len(tail_or_meta)] = tail_or_meta
        self.meta_cursor = end
        return nid

    def put_extended_inode(self, mode: int, size: int, datalayout: int, i_u: int = 0,
                           xattr_icount: int = 0, tail_or_meta: bytes = b'', align_meta: int = 1) -> int:
        xattr_sz = 0 if xattr_icount == 0 else 12 + (xattr_icount - 1) * 4
        aligned = (self.meta_cursor + 31) & ~31
        nid = aligned // 32
        base_end = aligned + 64 + xattr_sz
        meta_start = ((base_end + align_meta - 1) & ~(align_meta - 1)) if align_meta > 1 else base_end
        end = meta_start + len(tail_or_meta)
        while end > len(self.meta_buf):
            self.meta_buf.extend(b'\x00' * self.block_size)
        i_format = (datalayout << 1) | 1
        struct.pack_into('<HHHHQII', self.meta_buf, aligned,
                         i_format, xattr_icount, mode, 0, size, i_u, 1)
        if tail_or_meta:
            self.meta_buf[meta_start:meta_start + len(tail_or_meta)] = tail_or_meta
        self.meta_cursor = end
        return nid

    def put_dir(self, entries: list[tuple[str, int, int]]) -> int:
        # entries: (name, nid, file_type)
        count = len(entries)
        nameoff = count * 12
        block = bytearray()
        names = bytearray()
        for name, nid, ft in entries:
            raw = name.encode('utf-8')
            block.extend(struct.pack('<QHBB', nid, nameoff + len(names), ft, 0))
            names.extend(raw)
        payload = bytes(block) + bytes(names)
        blk = self.alloc_block(payload)
        return self.put_compact_inode(stat.S_IFDIR | 0o755, len(payload), erofs.EROFS_INODE_FLAT_PLAIN, i_u=blk)

    def build(self) -> bytes:
        meta_blocks = max(3, (len(self.meta_buf) + self.block_size - 1) // self.block_size)
        # Keep meta within 3 blocks (12 KiB) for test images.
        assert meta_blocks <= 3
        meta_bytes = bytes(self.meta_buf[:3 * self.block_size])
        sb_block = bytearray(self.block_size)
        base = erofs.EROFS_SUPER_OFFSET
        struct.pack_into('<IIIBBH', sb_block, base + 0,
                         erofs.EROFS_MAGIC_V1, 0, 0, self.blkszbits, 0, self.root_nid)
        struct.pack_into('<III', sb_block, base + 0x24, 4 + len(self.data_blocks), 1, 0)
        struct.pack_into('<IHHHB', sb_block, base + 0x50,
                         self.feature_incompat, self.compr_algs, 0, 0, 0)
        struct.pack_into('<Q', sb_block, base + 0x60, self.packed_nid)
        if self.compr_cfgs:
            off = base + erofs.EROFS_SUPER_SIZE
            sb_block[off:off + len(self.compr_cfgs)] = self.compr_cfgs
        return bytes(sb_block) + meta_bytes + b''.join(self.data_blocks)


class ErofsReadonlyReaderTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def test_lz4_py_decoder_handles_extended_lengths_and_overlaps(self):
        raw = bytes([0xFF, 1]) + b'A' * 16 + bytes([0x10]) + b'B' * 300
        # Literal 'XYZ' then RLE repeat of 'Z' 20 times (offset=1, matchlen=20 -> 20-4=16 -> 15+1)
        lz4_overlap = bytes([(3 << 4) | 15]) + b'XYZ' + bytes([1, 0, 1])
        self.assertEqual(erofs._lz4_decompress_partial_py(lz4_overlap, 23), b'XYZ' + b'Z' * 20)
        self.assertEqual(erofs._lz4_decompress_partial_py(lz4_overlap, 10), b'XYZ' + b'Z' * 7)
        with self.assertRaises(OSError):
            erofs._lz4_decompress_partial_py(b'\x10A\x05\x00', 10)  # offset > output
        # Also verify literal-only extended > 15 + 255
        big = bytes((i % 251 for i in range(600)))
        self.assertEqual(erofs._lz4_decompress_partial_py(_lz4_literal_block(big), len(big)), big)
        self.assertEqual(erofs._lz4_decompress_partial_py(raw[:2], 1), bytes([raw[1]]))

    def test_plain_inline_chunk_and_extended_xattr_layouts(self):
        img = _ErofsImageBuilder()
        plain_data = b'PLAIN-FONT-' * 500
        plain_blk = img.alloc_blocks(plain_data)
        nid_plain = img.put_compact_inode(stat.S_IFREG | 0o644, len(plain_data), erofs.EROFS_INODE_FLAT_PLAIN, i_u=plain_blk)

        inline_head = b'H' * 4096
        inline_tail = b'TAIL-BYTES'
        inline_blk = img.alloc_block(inline_head)
        nid_inline = img.put_extended_inode(
            stat.S_IFREG | 0o644, len(inline_head) + len(inline_tail),
            erofs.EROFS_INODE_FLAT_INLINE, i_u=inline_blk, xattr_icount=2, tail_or_meta=inline_tail,
        )

        c0 = b'CHUNK0' * 700
        c2 = b'CHUNK2' * 200
        b0 = img.alloc_block(c0[:4096])
        b2 = img.alloc_block(c2)
        chunk_tbl = struct.pack('<HHI HHI HHI', 0, 0, b0, 0, 0, erofs.EROFS_NULL_ADDR, 0, 0, b2)
        nid_chunk = img.put_compact_inode(
            stat.S_IFREG | 0o644, 4096 + 4096 + len(c2),
            erofs.EROFS_INODE_CHUNK_BASED, i_u=erofs.EROFS_CHUNK_FORMAT_INDEXES | 0,
            tail_or_meta=chunk_tbl, align_meta=8,
        )

        nid_link = img.put_compact_inode(
            stat.S_IFLNK | 0o777, len('plain.ttf'), erofs.EROFS_INODE_FLAT_INLINE,
            tail_or_meta=b'plain.ttf',
        )

        fonts_nid = img.put_dir([
            ('plain.ttf', nid_plain, 1),
            ('inline.ttf', nid_inline, 1),
            ('chunk.ttf', nid_chunk, 1),
            ('alias.ttf', nid_link, 7),
        ])
        sys_nid = img.put_dir([('fonts', fonts_nid, 2)])
        img.root_nid = img.put_dir([('system', sys_nid, 2)])
        img.feature_incompat = erofs.EROFS_FEATURE_INCOMPAT_CHUNKED_FILE

        img_path = self.root / 'rom.erofs'
        img_path.write_bytes(img.build())

        out_dir = self.root / 'out'
        with erofs.ErofsBlockReader(img_path) as reader:
            res = reader.materialize_directory('system/fonts', out_dir, wanted_names={'alias.ttf', 'inline.ttf', 'chunk.ttf'})
            self.assertEqual(res, out_dir / 'system/fonts')
            self.assertTrue((res / 'alias.ttf').is_symlink())
            self.assertEqual(os.readlink(res / 'alias.ttf'), 'plain.ttf')
            self.assertEqual((res / 'plain.ttf').read_bytes(), plain_data)
            self.assertEqual((res / 'inline.ttf').read_bytes(), inline_head + inline_tail)
            self.assertEqual((res / 'chunk.ttf').read_bytes(), c0[:4096] + b'\x00' * 4096 + c2)

            meta_dir = self.root / 'meta'
            reader.materialize_directory('system/fonts', meta_dir, metadata_only=True)
            self.assertEqual((meta_dir / 'system/fonts/plain.ttf').stat().st_size, 0)
            self.assertEqual(os.readlink(meta_dir / 'system/fonts/alias.ttf'), 'plain.ttf')

    def test_compressed_full_lz4_lzma_deflate_interlaced_and_fragments(self):
        img = _ErofsImageBuilder(
            feature_incompat=(
                erofs.EROFS_FEATURE_INCOMPAT_ZERO_PADDING
                | erofs.EROFS_FEATURE_INCOMPAT_COMPR_CFGS
                | erofs.EROFS_FEATURE_INCOMPAT_ZTAILPACKING
                | erofs.EROFS_FEATURE_INCOMPAT_FRAGMENTS
            ),
            compr_algs=(1 << 0) | (1 << 1) | (1 << 2),
        )
        # compr_cfgs: LZ4 (14B), LZMA (14B: dict_size=65536), DEFLATE (6B: windowbits=15)
        img.compr_cfgs = (
            struct.pack('<H', 14) + struct.pack('<HH10s', 65536, 1, b'')
            + struct.pack('<H', 14) + struct.pack('<IH8s', 65536, 0, b'')
            + struct.pack('<H', 6) + struct.pack('<B5s', 15, b'')
        )

        # Packed inode with fragment bytes
        frag_blob = b'WHOLE-FRAGMENT-DATA-0123456789' + b'TAIL-FRAG'
        frag_blk = img.alloc_block(frag_blob)
        img.packed_nid = img.put_compact_inode(
            stat.S_IFREG | 0o644, len(frag_blob), erofs.EROFS_INODE_FLAT_PLAIN, i_u=frag_blk
        )

        # Whole-file fragment (highest bit of 8-byte map header set)
        hdr_whole = struct.pack('<Q', (1 << 63) | 0)
        nid_frag = img.put_compact_inode(
            stat.S_IFREG | 0o644, 30, erofs.EROFS_INODE_COMPRESSED_FULL,
            tail_or_meta=hdr_whole, align_meta=8,
        )

        # Compressed full: LZ4 big pcluster (2 blocks) + MicroLZMA + DEFLATE + PLAIN interlaced + tail fragment
        lzma_plain = b'MICRO-LZMA-CONTENT-' * 200
        props = 0x5D  # lc=3, lp=0, pb=2
        raw_lzma = lzma.compress(
            lzma_plain, format=lzma.FORMAT_RAW,
            filters=[{'id': lzma.FILTER_LZMA1, 'lc': 3, 'lp': 0, 'pb': 2, 'dict_size': 65536}],
        )
        lzma_p = b'\x00' * 20 + bytes([(~props) & 0xFF]) + raw_lzma
        b_lzma = img.alloc_block(lzma_p)

        defl_plain = (b'DEFLATE-DATA-' * 400)[:4096 + 200]
        cobj = zlib.compressobj(wbits=-15)
        raw_defl = cobj.compress(defl_plain) + cobj.flush()
        b_defl = img.alloc_block(b'\x00' * 10 + raw_defl)

        lz4_plain_8k = (b'LZ4-BIG-' * 1024)[:8192]
        lz4_big_stream = (
            bytes([(8 << 4) | 15]) + b'LZ4-BIG-' + bytes([8, 0])
            + bytes([255] * 32) + bytes([5])
        )
        b_lz4_big = img.alloc_blocks(b'\x00' * 100 + lz4_big_stream)

        lz4_4k_plain = (b'FRAG-HEAD-' * 420)[:4096]
        lz4_4k_stream = (
            bytes([(10 << 4) | 15]) + b'FRAG-HEAD-' + bytes([10, 0])
            + bytes([255] * 15) + bytes([242])
        )
        b_lz4_4k = img.alloc_block(b'\x00' * 50 + lz4_4k_stream)

        interlaced_text = b'INTERLACED-TAIL-DATA'
        clusterofs_lcn1 = 200
        raw_inter = bytearray(4096)
        raw_inter[clusterofs_lcn1:clusterofs_lcn1 + len(interlaced_text)] = interlaced_text
        b_inter = img.alloc_block(bytes(raw_inter))

        # File 1: LZ4 big_pcluster (2 blocks) + LZMA
        hdr1 = struct.pack('<IHBB', 0, erofs.Z_EROFS_ADVISE_BIG_PCLUSTER_1, (1 << 4) | 0, 0)
        idx1 = (
            struct.pack('<HHI', erofs.Z_EROFS_LCLUSTER_TYPE_HEAD1, 0, b_lz4_big)
            + struct.pack('<HHHH', erofs.Z_EROFS_LCLUSTER_TYPE_NONHEAD, 0, erofs.Z_EROFS_LI_D0_CBLKCNT | 2, 1)
            + struct.pack('<HHI', erofs.Z_EROFS_LCLUSTER_TYPE_HEAD2, 0, b_lzma)
        )
        nid_f1 = img.put_compact_inode(
            stat.S_IFREG | 0o644, 8192 + len(lzma_plain),
            erofs.EROFS_INODE_COMPRESSED_FULL, tail_or_meta=hdr1 + idx1, align_meta=8,
        )

        # File 2: DEFLATE + INTERLACED plain tail
        hdr2 = struct.pack('<IHBB', 0, erofs.Z_EROFS_ADVISE_INTERLACED_PCLUSTER, 2, 0)
        idx2 = (
            struct.pack('<HHI', erofs.Z_EROFS_LCLUSTER_TYPE_HEAD1, 0, b_defl)
            + struct.pack('<HHI', erofs.Z_EROFS_LCLUSTER_TYPE_PLAIN, clusterofs_lcn1, b_inter)
        )
        nid_f2 = img.put_compact_inode(
            stat.S_IFREG | 0o644, 4096 + clusterofs_lcn1 + len(interlaced_text),
            erofs.EROFS_INODE_COMPRESSED_FULL, tail_or_meta=hdr2 + idx2, align_meta=8,
        )

        # File 3: LZ4 head + tail fragment at offset 30 in packed_nid
        hdr3 = struct.pack('<IHBB', 30, erofs.Z_EROFS_ADVISE_FRAGMENT_PCLUSTER, 0, 0)
        idx3 = (
            struct.pack('<HHI', erofs.Z_EROFS_LCLUSTER_TYPE_HEAD1, 0, b_lz4_4k)
            + struct.pack('<HHI', erofs.Z_EROFS_LCLUSTER_TYPE_HEAD1, 0, 0)
        )
        nid_f3 = img.put_compact_inode(
            stat.S_IFREG | 0o644, 4096 + len(b'TAIL-FRAG'),
            erofs.EROFS_INODE_COMPRESSED_FULL, tail_or_meta=hdr3 + idx3, align_meta=8,
        )

        fonts_nid = img.put_dir([
            ('whole_frag.ttf', nid_frag, 1),
            ('lz4_lzma.ttf', nid_f1, 1),
            ('defl_inter.ttf', nid_f2, 1),
            ('tail_frag.ttf', nid_f3, 1),
        ])
        img.root_nid = img.put_dir([('fonts', fonts_nid, 2)])
        img_path = self.root / 'comp.erofs'
        img_path.write_bytes(img.build())

        with erofs.ErofsBlockReader(img_path) as reader:
            out_dir = self.root / 'out_comp'
            res = reader.materialize_directory(
                'fonts', out_dir,
                wanted_names={'whole_frag.ttf', 'lz4_lzma.ttf', 'defl_inter.ttf', 'tail_frag.ttf'},
            )
            self.assertEqual((res / 'whole_frag.ttf').read_bytes(), frag_blob[:30])
            self.assertEqual((res / 'lz4_lzma.ttf').read_bytes(), lz4_plain_8k + lzma_plain)
            self.assertEqual((res / 'defl_inter.ttf').read_bytes(), defl_plain + interlaced_text)
            self.assertEqual((res / 'tail_frag.ttf').read_bytes(), lz4_4k_plain + b'TAIL-FRAG')

    def test_compacted_2b_with_initial_4b_cross_pack_cblkcnt_and_inline(self):
        unit = (b'COMPACT-2B-' * 400)[:4096]
        # Build exact 4096-byte LZ4 stream: 11 literals 'COMPACT-2B-' + match(offset=11, len=4085 -> 4081 = 15 + 15*255 + 241)
        lz4_4k = bytes([(11 << 4) | 15]) + b'COMPACT-2B-' + bytes([11, 0]) + bytes([255] * 15) + bytes([241])
        # 8192-byte LZ4 stream: 11 literals + match(offset=11, len=8181 -> 8177 = 15 + 32*255 + 2)
        lz4_8k = bytes([(11 << 4) | 15]) + b'COMPACT-2B-' + bytes([11, 0]) + bytes([255] * 32) + bytes([2])
        self.assertEqual(erofs._lz4_decompress_partial_py(lz4_4k, 4096), unit)
        self.assertEqual(erofs._lz4_decompress_partial_py(lz4_8k, 8192), (b'COMPACT-2B-' * 800)[:8192])

        img2 = _ErofsImageBuilder(
            feature_incompat=erofs.EROFS_FEATURE_INCOMPAT_ZERO_PADDING | erofs.EROFS_FEATURE_INCOMPAT_ZTAILPACKING
        )
        # Allocate 21 lclusters:
        # lcn 0..1 (initial 2 entries, 4b): HEAD1, HEAD1 -> blocks b0, b0+1
        # lcn 2..17 (mid 16 entries, 2b): lcn 2..16 HEAD1 (15 blocks: b0+2 .. b0+16), lcn 17 HEAD1 (2 blocks: b0+17..b0+18)
        # lcn 18..20 (tail 3 entries, 4b): lcn 18 NONHEAD (CBLKCNT|2), lcn 19 HEAD1 (b0+19), lcn 20 HEAD1 (INLINE tail!)
        b0 = img2.alloc_block(lz4_4k)
        for _ in range(16):  # blocks b0+1 .. b0+16
            img2.alloc_block(lz4_4k)
        b_big = img2.alloc_blocks(lz4_8k)  # blocks b0+17 .. b0+18
        self.assertEqual(b_big, b0 + 17)
        b_tail_blk = img2.alloc_block(lz4_4k)  # block b0+19
        self.assertEqual(b_tail_blk, b0 + 19)

        inline_tail_plain = b'INLINE-TAIL-DATA'
        inline_lz4 = _lz4_literal_block(inline_tail_plain)

        # Place inode so ebase % 32 == 24 -> initial = (32 - 24)//4 = 2
        img2.meta_cursor = 16
        advise = (
            erofs.Z_EROFS_ADVISE_COMPACTED_2B
            | erofs.Z_EROFS_ADVISE_BIG_PCLUSTER_1
            | erofs.Z_EROFS_ADVISE_BIG_PCLUSTER_2
            | erofs.Z_EROFS_ADVISE_INLINE_PCLUSTER
        )
        hdr = struct.pack('<HH', 0, len(inline_lz4)) + struct.pack('<HBB', advise, 0, 0)

        p_init = _encode_compacted_pack([(0, 1), (0, 1)], b0, 12, 2, 8, 16)
        p_mid = _encode_compacted_pack([(0, 1)] * 16, b0 + 2, 12, 16, 32, 14)
        # Pack for lcn 18..19: idx 0 = NONHEAD(CBLKCNT|2), idx 1 = HEAD1; startblk_lo = b0+17 so +2 = b0+19
        p_tail0 = _encode_compacted_pack([(erofs.Z_EROFS_LI_D0_CBLKCNT | 2, 2), (0, 1)], b0 + 17, 12, 2, 8, 16)
        # Pack for lcn 20: idx 0 = HEAD1 (inline)
        p_tail1 = _encode_compacted_pack([(0, 1), (0, 1)], b0 + 20, 12, 2, 8, 16)

        nid_file = img2.put_compact_inode(
            stat.S_IFREG | 0o644, 20 * 4096 + len(inline_tail_plain),
            erofs.EROFS_INODE_COMPRESSED_COMPACT,
            tail_or_meta=hdr + p_init + p_mid + p_tail0 + p_tail1 + inline_lz4,
            align_meta=8,
        )
        fonts_nid = img2.put_dir([('compact2b.ttf', nid_file, 1)])
        img2.root_nid = img2.put_dir([('fonts', fonts_nid, 2)])
        img_path = self.root / 'compact2b.erofs'
        img_path.write_bytes(img2.build())

        with erofs.ErofsBlockReader(img_path) as reader:
            out_dir = self.root / 'out2b'
            res = reader.materialize_directory('fonts', out_dir, wanted_names={'compact2b.ttf'})
            got = (res / 'compact2b.ttf').read_bytes()
            expected = unit * 17 + (b'COMPACT-2B-' * 800)[:8192] + unit + inline_tail_plain
            self.assertEqual(got, expected)

    def test_compacted_2b_without_big_pcluster(self):
        unit = (b'NO-BIG-PCL-' * 400)[:4096]
        lz4_4k = bytes([(11 << 4) | 15]) + b'NO-BIG-PCL-' + bytes([11, 0]) + bytes([255] * 15) + bytes([241])
        img = _ErofsImageBuilder(feature_incompat=erofs.EROFS_FEATURE_INCOMPAT_ZERO_PADDING)
        b0 = img.alloc_block(lz4_4k)
        for _ in range(15):
            img.alloc_block(lz4_4k)
        # ebase % 32 == 0 -> initial = 0, mid_2b = 16
        img.meta_cursor = 24
        hdr = struct.pack('<IHBB', 0, erofs.Z_EROFS_ADVISE_COMPACTED_2B, 0, 0)
        # When !big_pcluster, kernel unpack_compacted_index starts nblk = 1
        p_mid = _encode_compacted_pack([(0, 1)] * 16, b0 - 1, 12, 16, 32, 14)
        nid_file = img.put_compact_inode(
            stat.S_IFREG | 0o644, 16 * 4096,
            erofs.EROFS_INODE_COMPRESSED_COMPACT,
            tail_or_meta=hdr + p_mid, align_meta=8,
        )
        fonts_nid = img.put_dir([('plain2b.ttf', nid_file, 1)])
        img.root_nid = img.put_dir([('fonts', fonts_nid, 2)])
        img_path = self.root / 'nobig2b.erofs'
        img_path.write_bytes(img.build())

        with erofs.ErofsBlockReader(img_path) as reader:
            out_dir = self.root / 'out_nobig2b'
            res = reader.materialize_directory('fonts', out_dir, wanted_names={'plain2b.ttf'})
            self.assertEqual((res / 'plain2b.ttf').read_bytes(), unit * 16)

    def test_stock_readonly_view_uses_erofs_fallback_when_loop_eio_and_nomount_active(self):
        img = _ErofsImageBuilder()
        cjk_bytes = b'STOCK-CJK-TTC-BYTES'
        blk = img.alloc_block(cjk_bytes)
        nid_cjk = img.put_compact_inode(stat.S_IFREG | 0o644, len(cjk_bytes), erofs.EROFS_INODE_FLAT_PLAIN, i_u=blk)
        fonts_nid = img.put_dir([('NotoSansCJK-Regular.ttc', nid_cjk, 1)])
        sys_nid = img.put_dir([('fonts', fonts_nid, 2)])
        img.root_nid = img.put_dir([('system', sys_nid, 2)])
        img_path = self.root / 'system.erofs'
        img_path.write_bytes(img.build())

        mountinfo = f'10 1 254:22 / / ro,relatime shared:1 - erofs {img_path} ro,seclabel\n'
        view = StockReadonlyView()
        view.libc = object()  # prevent _isolate() syscalls
        view.base = self.root / 'stock-readonly'
        view.base.mkdir()

        def fake_read_text(path_self, *args, **kwargs):
            if str(path_self) == '/proc/1/mountinfo':
                return mountinfo
            raise FileNotFoundError(str(path_self))

        with patch.object(StockReadonlyView, '_resolve_block_device',
                          return_value=(img_path, os.stat_result((stat.S_IFBLK | 0o600, 0, 0xFE16, 1, 0, 0, 0, 0, 0, 0)))), \
             patch.object(StockReadonlyView, '_probe_stock_block', return_value=4096), \
             patch.object(StockReadonlyView, '_nomount_redirection_absent', return_value=False), \
             patch('subprocess.run', side_effect=OSError(errno.EIO, 'loop EIO')), \
             patch.object(Path, 'resolve', lambda self_p, strict=False: self_p), \
             patch.object(Path, 'read_text', fake_read_text):
            picked = view.pick(Path('/system/fonts'), wanted_names={'NotoSansCJK-Regular.ttc'})
            self.assertIsNotNone(picked)
            self.assertEqual((picked / 'NotoSansCJK-Regular.ttc').read_bytes(), cjk_bytes)
            with self.assertRaises(OSError):
                view.pick(Path('/system'))  # un-scoped whole directory blocked
            view.close()
        self.assertFalse(view.base.exists())

    def test_ensure_expansion_follows_coloros_data_bridge_links(self):
        module = self.root / 'module'
        (module / 'config').mkdir(parents=True)
        sys_fonts = self.root / 'system/fonts'
        prod_fonts = self.root / 'product/fonts'
        bridge = self.root / 'data/format_unclear/font'
        view_sys = self.root / 'view/system/fonts'
        view_prod = self.root / 'view/product/fonts'
        for d in (sys_fonts, prod_fonts, bridge, view_sys, view_prod):
            d.mkdir(parents=True)

        # In view_sys, Sans.ttf -> /.../data/format_unclear/font/Sans.ttf -> /.../product/fonts/RealSans.ttf
        os.symlink(str(bridge / 'Sans.ttf'), view_sys / 'Sans.ttf')
        os.symlink(str(prod_fonts / 'RealSans.ttf'), bridge / 'Sans.ttf')
        (view_prod / 'RealSans.ttf').write_bytes(b'REAL-SANS-DATA')

        calls = []

        class _FakeView:
            def pick(self, logical, *, wanted_names=None, target_subdir=None, metadata_only=False):
                calls.append((logical, frozenset(wanted_names) if wanted_names is not None else None))
                if logical == sys_fonts:
                    return view_sys
                if logical == prod_fonts:
                    return view_prod
                return None

            def close(self):
                pass

        with patch.object(inventory, 'LOGICAL_FONT_ROOTS', (('system', sys_fonts), ('product', prod_fonts))), \
             patch.object(inventory, 'DATA_FONT_LINK_ROOTS', frozenset({bridge})), \
             patch.object(snapshot, 'resolve', side_effect=lambda name, mod: None if 'capture' not in str(mod) else None), \
             patch.object(snapshot, 'capture', return_value={'state': 'complete'}) as cap, \
             patch.dict(sys.modules, {'stock_readonly_view': type('M', (), {'StockReadonlyView': _FakeView})}):
            with self.assertRaises(ValueError):
                # resolve stays None in mock, so ensure_expansion verifies unavailability cleanly
                snapshot.ensure_expansion(module, [str(sys_fonts / 'Sans.ttf')])
            self.assertIn((prod_fonts, frozenset({'RealSans.ttf'})), calls)
            self.assertEqual(len(cap.call_args.kwargs['views'][0]), 2)


if __name__ == '__main__':
    unittest.main(verbosity=2)

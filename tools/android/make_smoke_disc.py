#!/usr/bin/env python3
"""Build the original PSXRecomp smoke-test program and its test disc.

Outputs in --out-dir:
  PSXR_000.01             PS-X EXE built from tests/android_smoke/homebrew (serial PSXR-00001)
  psxrecomp-smoke.bin/cue Mode 2 Form 1 CUE/BIN, one data track, EDC/ECC filled
  psxrecomp-smoke.chd     the same disc as CHD (when chdman is available)

Needs a MIPS I cross compiler (mipsel-linux-gnu-gcc by default, --cc to change).
Everything in the image is original to this repository; no BIOS or game data.
"""
import argparse
import shutil
import struct
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "tests" / "android_smoke" / "homebrew"
LOAD_ADDRESS = 0x80010000
STACK_TOP = 0x801FFF00
SECTOR = 2048
RAW = 2352
PREGAP_LBA = 150
# The runtime identifies a disc by the serial in its boot file name.
EXE_NAME = "PSXR_000.01"

# ---------------------------------------------------------------- program


def build_exe(cc: str, objcopy: str, nm: str, work: Path) -> bytes:
    flags = ["-march=r3000", "-mabi=32", "-mno-abicalls", "-fno-pic", "-G0", "-msoft-float",
             "-O2", "-ffreestanding", "-fno-builtin", "-nostdlib", "-static", "-Wl,--build-id=none", "-Wall", "-Werror"]
    elf = work / "psxtest.elf"
    subprocess.run([cc, *flags, "-T", str(SRC / "link.ld"), "-o", str(elf),
                    str(SRC / "crt0.S"), str(SRC / "main.c"), "-lgcc"], check=True)
    flat = work / "psxtest.bin"
    subprocess.run([objcopy, "-O", "binary", "--only-section=.text", "--only-section=.rodata",
                    "--only-section=.data", str(elf), str(flat)], check=True)
    symbols = {}
    for line in subprocess.run([nm, str(elf)], check=True, capture_output=True,
                               text=True).stdout.splitlines():
        parts = line.split()
        if len(parts) == 3:
            symbols[parts[2]] = int(parts[0], 16)
    entry = struct.unpack_from("<I", elf.read_bytes(), 24)[0]
    text = flat.read_bytes()
    text_size = symbols["__text_end"] - LOAD_ADDRESS
    if len(text) > text_size:
        raise SystemExit("program image is larger than its declared text size")
    text = text.ljust(text_size, b"\0")
    header = bytearray(2048)
    header[0:8] = b"PS-X EXE"
    struct.pack_into("<IIIIIIIIII", header, 0x10,
                     entry, 0, LOAD_ADDRESS, len(text), 0, 0,
                     symbols["__bss_start"], symbols["__bss_end"] - symbols["__bss_start"],
                     STACK_TOP, 0)
    marker = b"PSXRECOMP ANDROID SMOKE TEST"
    header[0x4C:0x4C + len(marker)] = marker
    return bytes(header) + text

# ---------------------------------------------------------------- ISO 9660


def both16(value: int) -> bytes:
    return struct.pack("<H", value) + struct.pack(">H", value)


def both32(value: int) -> bytes:
    return struct.pack("<I", value) + struct.pack(">I", value)


DATE7 = bytes([126, 12, 9, 12, 0, 0, 0])          # 2026-12-09 12:00:00 UTC
DATE17 = b"2026120912000000\0"


def dir_record(name: bytes, lba: int, size: int, is_dir: bool) -> bytes:
    body = bytearray()
    body += bytes([0, 0])                           # length (patched), ext attr
    body += both32(lba) + both32(size) + DATE7
    body += bytes([2 if is_dir else 0, 0, 0]) + both16(1)
    body += bytes([len(name)]) + name
    if len(body) % 2:
        body += b"\0"
    body[0] = len(body)
    return bytes(body)


def padded(text: str, length: int) -> bytes:
    return text.encode("ascii").ljust(length, b" ")


def build_iso(files: list) -> list:
    """files: [(iso_name, data)] sorted by name. Returns 2048-byte sectors."""
    root_lba, first_file = 20, 21
    layout, lba = [], first_file
    for name, data in files:
        layout.append((name, lba, data))
        lba += max(1, (len(data) + SECTOR - 1) // SECTOR)
    total = lba + 150                               # trailing gap after the files

    root = bytearray()
    root += dir_record(b"\0", root_lba, SECTOR, True)
    root += dir_record(b"\1", root_lba, SECTOR, True)
    for name, file_lba, data in layout:
        root += dir_record(name.encode("ascii") + b";1", file_lba, len(data), False)
    root = bytes(root).ljust(SECTOR, b"\0")

    path_l = bytes([1, 0]) + struct.pack("<I", root_lba) + struct.pack("<H", 1) + b"\0\0"
    path_m = bytes([1, 0]) + struct.pack(">I", root_lba) + struct.pack(">H", 1) + b"\0\0"

    pvd = bytearray(SECTOR)
    pvd[0:7] = b"\x01CD001\x01"
    pvd[8:40] = padded("PLAYSTATION", 32)
    pvd[40:72] = padded("PSXRECOMP_SMOKE", 32)
    pvd[80:88] = both32(total)
    pvd[120:124] = both16(1)
    pvd[124:128] = both16(1)
    pvd[128:132] = both16(SECTOR)
    pvd[132:140] = both32(len(path_l))
    struct.pack_into("<I", pvd, 140, 18)
    struct.pack_into(">I", pvd, 148, 19)
    pvd[156:190] = dir_record(b"\0", root_lba, SECTOR, True)
    pvd[190:318] = padded("", 128)
    pvd[318:446] = padded("PSXRECOMP", 128)
    pvd[446:574] = padded("", 128)
    pvd[574:702] = padded("PSXRECOMP MAKE_SMOKE_DISC", 128)
    pvd[702:813] = padded("", 111)
    for offset in (813, 830, 847, 864):
        pvd[offset:offset + 17] = DATE17 if offset != 847 else b"0" * 16 + b"\0"
    pvd[881] = 1

    terminator = bytearray(SECTOR)
    terminator[0:7] = b"\xffCD001\x01"

    sectors = [bytes(SECTOR)] * 16 + [bytes(pvd), bytes(terminator),
                                       path_l.ljust(SECTOR, b"\0"), path_m.ljust(SECTOR, b"\0"),
                                       root]
    for _, _, data in layout:
        count = max(1, (len(data) + SECTOR - 1) // SECTOR)
        data = data.ljust(count * SECTOR, b"\0")
        sectors += [data[i * SECTOR:(i + 1) * SECTOR] for i in range(count)]
    sectors += [bytes(SECTOR)] * (total - len(sectors))
    return sectors

# ---------------------------------------------------------------- raw sectors

ECC_F = [0] * 256
ECC_B = [0] * 256
EDC = [0] * 256
for _i in range(256):
    _j = ((_i << 1) ^ (0x11D if _i & 0x80 else 0)) & 0xFF
    ECC_F[_i] = _j
    ECC_B[_i ^ _j] = _i
    _e = _i
    for _ in range(8):
        _e = (_e >> 1) ^ (0xD8018001 if _e & 1 else 0)
    EDC[_i] = _e


def edc(data: bytes) -> int:
    value = 0
    for byte in data:
        value = (value >> 8) ^ EDC[(value ^ byte) & 0xFF]
    return value


def ecc_block(src: bytes, major_count: int, minor_count: int, major_mult: int,
              minor_inc: int) -> bytes:
    size = major_count * minor_count
    out = bytearray(major_count * 2)
    for major in range(major_count):
        index = (major >> 1) * major_mult + (major & 1)
        a = b = 0
        for _ in range(minor_count):
            value = src[index]
            index += minor_inc
            if index >= size:
                index -= size
            a ^= value
            b ^= value
            a = ECC_F[a]
        a = ECC_B[ECC_F[a] ^ b]
        out[major] = a
        out[major + major_count] = a ^ b
    return bytes(out)


def bcd(value: int) -> int:
    return ((value // 10) << 4) | (value % 10)


def raw_sector(lba: int, data: bytes, submode: int) -> bytes:
    sector = bytearray(RAW)
    sector[0:12] = b"\x00" + b"\xff" * 10 + b"\x00"
    absolute = lba + PREGAP_LBA
    sector[12:16] = bytes([bcd(absolute // 4500), bcd(absolute // 75 % 60), bcd(absolute % 75), 2])
    sub = bytes([0, 0, submode, 0])
    sector[16:24] = sub + sub
    sector[24:2072] = data
    struct.pack_into("<I", sector, 2072, edc(sector[16:2072]))
    header = bytes(sector[12:16])
    sector[12:16] = b"\0\0\0\0"                    # Mode 2: ECC ignores the header
    sector[2076:2248] = ecc_block(bytes(sector[12:]), 86, 24, 2, 86)
    sector[2248:2352] = ecc_block(bytes(sector[12:]), 52, 43, 86, 88)
    sector[12:16] = header
    return bytes(sector)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out-dir", type=Path, required=True)
    parser.add_argument("--cc", default="mipsel-linux-gnu-gcc")
    parser.add_argument("--objcopy", default="mipsel-linux-gnu-objcopy")
    parser.add_argument("--nm", default="mipsel-linux-gnu-nm")
    parser.add_argument("--no-chd", action="store_true")
    args = parser.parse_args()

    out = args.out_dir.resolve()
    out.mkdir(parents=True, exist_ok=True)
    exe = build_exe(args.cc, args.objcopy, args.nm, out)
    (out / EXE_NAME).write_bytes(exe)
    cnf = b"BOOT = cdrom:\\" + EXE_NAME.encode() + b";1\r\nTCB = 4\r\nEVENT = 16\r\nSTACK = 801FFF00\r\n"

    sectors = build_iso(sorted([(EXE_NAME, exe), ("SYSTEM.CNF", cnf)]))
    last_of_file = {17}
    with (out / "psxrecomp-smoke.bin").open("wb") as stream:
        for lba, data in enumerate(sectors):
            stream.write(raw_sector(lba, data, 0x89 if lba in last_of_file else 0x08))
    (out / "psxrecomp-smoke.cue").write_text(
        'FILE "psxrecomp-smoke.bin" BINARY\n  TRACK 01 MODE2/2352\n    INDEX 01 00:00:00\n',
        encoding="ascii")

    if not args.no_chd:
        chdman = shutil.which("chdman")
        if not chdman:
            print("chdman not found: CHD not written (use --no-chd to skip)", file=sys.stderr)
            return 1
        chd = out / "psxrecomp-smoke.chd"
        chd.unlink(missing_ok=True)
        subprocess.run([chdman, "createcd", "-i", str(out / "psxrecomp-smoke.cue"),
                        "-o", str(chd)], check=True, stdout=subprocess.DEVNULL)
    print(f"smoke disc: {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

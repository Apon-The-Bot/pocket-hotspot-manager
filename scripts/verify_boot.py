"""Offline consistency checks for the lavender 20260817 release only."""
import argparse
import gzip
import hashlib
from pathlib import Path
import struct
import zlib


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def boot_descriptor(meta):
    require(len(meta) >= 256 and meta[:4] == b"AVB0", "Invalid VBMeta")
    auth, aux = struct.unpack_from(">QQ", meta, 12)
    offset, size = struct.unpack_from(">QQ", meta, 96)
    require(256 + auth + aux <= len(meta) and offset + size <= aux, "Invalid blocks")
    pos = 256 + auth + offset
    end = pos + size
    result = None
    while pos < end:
        require(pos + 16 <= end, "Missing descriptor header")
        tag, n = struct.unpack_from(">QQ", meta, pos)
        pos += 16
        require(pos + n <= end and n % 8 == 0, "Invalid descriptor length")
        require(tag != 4, "Chained partitions unsupported")
        if tag == 2:
            require(n >= 116, "Short hash descriptor")
            length, algo, name, salt, digest = struct.unpack_from(">Q32sIII", meta, pos)
            start = pos + 116
            require(116 + name + salt + digest <= n, "Invalid hash fields")
            if meta[start:start + name] == b"boot":
                require(result is None, "Duplicate boot descriptor")
                require(algo.rstrip(b"\0") == b"sha256" and digest == 32, "Unexpected hash")
                start += name
                split = start + salt
                result = length, meta[start:split], meta[split:split + digest]
        pos += n
    require(result is not None, "Missing boot descriptor")
    return result, hashlib.sha256(meta[:256 + auth + aux]).hexdigest()


def verify(image, meta):
    require(len(image) == 67108864 and image[:8] == b"ANDROID!", "Wrong boot image")
    require(struct.unpack_from("<I4xI20xI", image, 8) == (20218075, 3896960, 2),
            "Unexpected boot header")
    (length, salt, digest), meta_hash = boot_descriptor(meta)
    require(0 < length <= len(image), "Invalid protected length")
    require(hashlib.sha256(salt + image[:length]).digest() == digest, "AVB mismatch")
    require(zlib.crc32(image) == 0x2c38dc82, "Archive CRC mismatch")
    sha = hashlib.sha256(image).hexdigest()
    require(sha == "6abe3303ddeba4d9d8a438bdd68fd208217c8dd713d154d7a572e4f36c75699d",
            "Different from the previously inspected candidate")
    require(meta_hash == "be0fb37e62b4016a6a436eb2acf3bc73c818810c6b280d901df072986724eacf",
            "Different from the previously inspected archive metadata")
    return sha, meta_hash


def check_kernel(image, config):
    # Only decompress the specific candidate after verifying its pinned digest.
    kernel = zlib.decompress(image[4096:4096 + 20218075], 31)
    require(b"4.19.325-cip135-st19-SouthWest-NG-0.17.3-dynamic" in kernel,
            "Unexpected kernel release")
    require(b"#2 SMP PREEMPT Mon Aug 17 08:03:22 UTC 2026" in kernel,
            "Unexpected kernel build")
    start = kernel.index(b"IKCFG_ST") + 8
    end = kernel.index(b"IKCFG_ED", start)
    require(gzip.decompress(kernel[start:end]) == gzip.decompress(config),
            "Kernel configuration differs")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("boot", type=Path)
    parser.add_argument("vbmeta", type=Path)
    parser.add_argument("--device-backup", type=Path)
    parser.add_argument("--config", type=Path)
    args = parser.parse_args()
    image = args.boot.read_bytes()
    sha, meta = verify(image, args.vbmeta.read_bytes())
    print("Archive consistent. Signing trust not established.")
    print("Boot SHA-256:", sha)
    print("VBMeta digest:", meta)
    if args.config:
        check_kernel(image, args.config.read_bytes())
        print("Kernel release, build and supplied configuration match.")
    if args.device_backup:
        require(not args.boot.samefile(args.device_backup), "Need independent backup")
        require(image == args.device_backup.read_bytes(), "Device backup differs")
        print("Supplied backup matches byte for byte.")
    else:
        print("Device comparison pending.")

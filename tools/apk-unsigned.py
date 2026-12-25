#!/usr/bin/env python3
"""Usage: apk-unsigned.py APK

Prints the SHA-256 of APK without its signature: the bytes the build made, which anyone can rebuild
(tools/reproduce.sh). An APK's signature (v2 and later) is one block between the last file and the
zip's table of contents, after zeros that align it, so taking those out and moving one offset back
undoes the signing exactly. Anything else in that gap is an error, not ignored.
"""
import hashlib
import struct
import sys

END_RECORD = b"PK\x05\x06"
BLOCK_MAGIC = b"APK Sig Block 42"


def unsigned(apk: bytes) -> bytes:
    end = apk.rfind(END_RECORD)
    if end < 0 or end + 22 + struct.unpack_from("<H", apk, end + 20)[0] != len(apk):
        raise ValueError("not a zip file")
    directory = struct.unpack_from("<I", apk, end + 16)[0]
    if apk[directory - 16:directory] != BLOCK_MAGIC:
        return apk
    # The block's length is stored at both of its ends, and counts all but the first of the two.
    size = struct.unpack_from("<Q", apk, directory - 24)[0]
    start = directory - size - 8
    if start < 0 or struct.unpack_from("<Q", apk, start)[0] != size:
        raise ValueError("damaged signing block")
    files_end = end_of_files(apk, directory, end)
    if files_end > start or any(apk[files_end:start]):
        raise ValueError("unexpected data before the signing block")
    record = bytearray(apk[end:])
    struct.pack_into("<I", record, 16, files_end)
    return apk[:files_end] + apk[directory:end] + bytes(record)


def end_of_files(apk: bytes, directory: int, end: int) -> int:
    last = 0
    entry = directory
    while entry < end:
        if apk[entry:entry + 4] != b"PK\x01\x02":
            raise ValueError("damaged table of contents")
        flags = struct.unpack_from("<H", apk, entry + 8)[0]
        packed = struct.unpack_from("<I", apk, entry + 20)[0]
        name, extra, comment = struct.unpack_from("<HHH", apk, entry + 28)
        local = struct.unpack_from("<I", apk, entry + 42)[0]
        if flags & 8:
            raise ValueError("a file with a trailing descriptor")
        local_name, local_extra = struct.unpack_from("<HH", apk, local + 26)
        last = max(last, local + 30 + local_name + local_extra + packed)
        entry += 46 + name + extra + comment
    return last


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    with open(sys.argv[1], "rb") as file:
        print(hashlib.sha256(unsigned(file.read())).hexdigest())

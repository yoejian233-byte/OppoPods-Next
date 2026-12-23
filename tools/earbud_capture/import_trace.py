"""Validate a reviewed, fresh Capture.tsv before importing it as an offline test fixture."""
import argparse
from pathlib import Path

PIDS = {"067410", "06E010"}
# Only complete single-packet status messages from this capture component.
COMMANDS = {0x0100, 0x0101, 0x0103, 0x0105, 0x0106, 0x0109, 0x010B, 0x010C,
            0x010D, 0x010F, 0x0114, 0x0123, 0x012A, 0x0200, 0x0201, 0x0205}


def control_write(pid, cmd, body):
    if cmd == 0x0403:
        return len(body) == 2 and body[1] in (0, 1) and (
            body[0] in (0x11, 0x18) or (pid == "06E010" and body[0] == 0x1B))
    if cmd == 0x0406:
        return len(body) == 1 and body[0] in ({0, 1, 2, 3, 7} if pid == "067410" else {0, 1, 2, 3, 4})
    if cmd == 0x0404:
        return pid == "067410" and len(body) == 3 and body[:2] == bytes([1, 1]) and body[2] in (1, 2, 4, 16, 32, 64, 128)
    return pid == "067410" and cmd == 0x0422 and len(body) == 1 and body[0] <= 2


def approved_exchange(pid, cmd, direction, body, controls):
    if (direction == "RX") != bool(cmd & 0x8000):
        return False
    base = cmd & 0x7fff
    if base in COMMANDS:
        return True
    if not controls:
        return False
    if direction == "TX":
        return control_write(pid, cmd, body)
    # The associated outbound command and sequence are checked against pending below.
    return base in (0x0403, 0x0404, 0x0406, 0x0422) and len(body) == 1


def validate(lines, controls=False):
    start = None
    last = -1
    pending = {}
    seen, identified, firmware = set(), set(), set()
    output = ["# elapsed_ms\tproduct\tdirection\topov1_hex"]
    for line, text in enumerate(lines, 1):
        if text.startswith("#"):
            continue
        raw_ms, pid, direction, raw_hex = text.split("\t")
        ms = int(raw_ms)
        if ms < 1500 or ms < last or pid not in PIDS or direction not in ("RX", "TX"):
            raise ValueError(f"unexpected source, initial backlog or timestamp on line {line}")
        if start is None:
            start = ms
        last = ms
        seen.add(pid)
        frame = bytes.fromhex(raw_hex)
        if not (9 <= len(frame) <= 129 and frame[0] == 170 and frame[1] == len(frame)-2
                and frame[2:4] == bytes(2) and int.from_bytes(frame[7:9], "little") == len(frame)-9):
            raise ValueError(f"invalid single frame on line {line}")
        cmd = int.from_bytes(frame[4:6], "little")
        body = frame[9:]
        base = cmd & 0x7fff
        key = pid, base, frame[6]
        if controls and direction == "RX" and cmd in (0x0504, 0x0510):
            if not (control_write(pid, 0x0406 if cmd == 0x0504 else 0x0422, body)
                    or (pid == "06E010" and cmd == 0x0510 and body in (b"\x00", b"\x01"))):
                raise ValueError(f"unexpected control push on line {line}")
        elif controls and direction == "RX" and cmd == 0x0204 and body[:1] == bytes([3]):
            if pid != "067410" or len(body) != 5 or body[1:3] not in (bytes([1, 1]), bytes([4, 1])):
                raise ValueError(f"unexpected noise report on line {line}")
        elif direction == "RX" and cmd == 0x0204:
            if len(body) < 2 or body[0] not in (1, 2) or len(body) != 2 + body[1]*2:
                raise ValueError(f"unreviewed event on line {line}")
        elif not approved_exchange(pid, cmd, direction, body, controls):
            raise ValueError(f"unreviewed command or direction on line {line}")
        elif direction == "TX":
            if key in pending:
                raise ValueError(f"duplicate request on line {line}")
            pending[key] = line
        else:
            if pending.pop(key, None) is None:
                raise ValueError(f"unmatched reply on line {line}")
            if cmd == 0x8103:
                if body != bytes([0]) + bytes.fromhex(pid)[::-1]:
                    raise ValueError(f"wrong PID on line {line}")
                identified.add(pid)
            if cmd == 0x8105:
                if not body[2:] or any(b not in b"0123456789," for b in body[2:]):
                    raise ValueError(f"unexpected firmware on line {line}")
                firmware.add(pid)
        output.append(f"{ms-start}\t{pid}\t{direction}\t{frame.hex().upper()}")
    if pending or not seen or seen != identified or seen != firmware:
        raise ValueError("incomplete recording: missing response, product ID or firmware")
    return "\n".join(output) + "\n"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--controls", action="store_true", help="Allow reviewed control messages for X3 and Clip2")
    args = parser.parse_args()
    data = validate(args.source.read_text(encoding="ascii").splitlines(), controls=args.controls)
    with args.output.open("x", encoding="ascii", newline="\n") as f:
        f.write(data)
    print(f"Validated {data.count(chr(10))-1} frames")

"""Create a non-musical gap test and measure a lossless PCM loopback recording."""

import argparse
import random
import struct
import wave
from pathlib import Path

RATE = 48000
FRAMES = 6 * RATE


def marker(seed):
    rng = random.Random(seed)
    return b"".join(struct.pack("<hh", value, value)
                    for value in (rng.randint(-800, 800) for _ in range(512)))


LEFT = marker(1)
RIGHT = marker(2)


def generate(folder):
    folder.mkdir(parents=True, exist_ok=True)
    for name, data in (("01-before.wav", bytes(FRAMES * 4 - len(LEFT)) + LEFT),
                       ("02-after.wav", RIGHT + bytes(FRAMES * 4 - len(RIGHT)))):
        with (folder / name).open("xb") as raw, wave.open(raw, "wb") as out:
            out.setparams((2, 2, RATE, 0, "NONE", "not compressed"))
            out.writeframes(data)


def separation(pcm):
    before, after = pcm.find(LEFT), pcm.find(RIGHT)
    if (before < 0 or after < before or before % 4 or after % 4 or
            pcm.find(LEFT, before + 1) >= 0 or pcm.find(RIGHT, after + 1) >= 0):
        raise ValueError("Expected exactly one intact pair of digital markers in order")
    return (after - before - len(LEFT)) // 4


def measure(path):
    with wave.open(str(path), "rb") as source:
        if (source.getnchannels(), source.getsampwidth(), source.getframerate()) != (2, 2, RATE):
            raise ValueError("Capture must be stereo signed 16-bit PCM at 48 kHz")
        if source.getnframes() > RATE * 60:
            raise ValueError("Trim the capture to one transition under 60 seconds")
        gap = separation(source.readframes(source.getnframes()))
    print(f"{gap} extra frames between markers ({1000 * gap / RATE:.4f} ms)")
    return int(gap != 0)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--generate", type=Path, metavar="DIRECTORY")
    group.add_argument("--measure", type=Path, metavar="LOOPBACK.wav")
    args = parser.parse_args()
    if args.generate is not None:
        generate(args.generate)
    else:
        raise SystemExit(measure(args.measure))

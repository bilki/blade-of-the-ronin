#!/usr/bin/env python3
"""Checks the sound files in assets/audio/ for the faults that make a sound useless on a phone.

A file fails if it is silent or quiet, has a DC offset, is mostly low rumble that small speakers cannot play, or
has the wrong format. Exits non-zero on any failure, so CI can run it.
"""
import glob
import math
import os
import struct
import sys
import wave

HERE = os.path.dirname(os.path.abspath(__file__))
FILES = sorted(glob.glob(os.path.join(HERE, "..", "assets", "audio", "*.wav")))
EXPECTED = {"strike-hit", "strike-whiff", "blocked", "parried", "step", "guard", "balance-broken", "victory", "defeat", "ui-click"}

failures = []


def fail(name, why):
    failures.append("%s: %s" % (name, why))


found = {os.path.basename(f)[:-4] for f in FILES}
for missing in sorted(EXPECTED - found):
    fail(missing, "file is missing")

print("%-16s %5s %9s %9s %8s %9s" % ("file", "ms", "peak dB", "rms dB", "dc %", "approx Hz"))
for path in FILES:
    name = os.path.basename(path)[:-4]
    with wave.open(path) as w:
        channels, width, rate, n = w.getnchannels(), w.getsampwidth(), w.getframerate(), w.getnframes()
        data = struct.unpack("<%dh" % n, w.readframes(n)) if width == 2 else ()
    if width != 2 or channels != 1:
        fail(name, "must be 16-bit mono")
        continue
    ms = n * 1000 / rate
    peak = max(abs(x) for x in data) / 32767
    rms = math.sqrt(sum(x * x for x in data) / n) / 32767
    mean = sum(data) / n / 32767
    crossings = sum(1 for a, b in zip(data, data[1:]) if (a < 0) != (b < 0))
    hz = crossings / 2 / (n / rate)
    db = lambda v: 20 * math.log10(max(v, 1e-9))
    print("%-16s %5.0f %9.1f %9.1f %8.2f %9.0f" % (name, ms, db(peak), db(rms), abs(mean) / max(peak, 1e-9) * 100, hz))
    if not 30 <= ms <= 1200:
        fail(name, "duration %.0f ms is outside 30 to 1200 ms" % ms)
    if peak < 0.7:
        fail(name, "peak %.1f dBFS is too quiet (needs at least -3 dBFS)" % db(peak))
    if db(rms) < -24:
        fail(name, "rms %.1f dBFS is too quiet to hear on a phone (needs at least -24 dBFS)" % db(rms))
    if abs(mean) / max(peak, 1e-9) > 0.02:
        fail(name, "DC offset: the file is mostly a slow pulse, not sound")
    if hz < 350:
        fail(name, "about %.0f Hz on average: too low for phone speakers (needs at least 350 Hz)" % hz)

# The music loops are MP3s made by make-music.py. Decoding them needs ffmpeg, so CI only checks they are there and small.
MUSIC = {"music-menu", "music-duel"}
for name in sorted(MUSIC):
    path = os.path.join(HERE, "..", "assets", "audio", name + ".mp3")
    if not os.path.exists(path):
        fail(name, "music file is missing (run scripts/make-music.py)")
    elif not 100_000 <= os.path.getsize(path) <= 1_000_000:
        fail(name, "music file is %d KB, expected 100 to 1000 KB" % (os.path.getsize(path) // 1024))
    else:
        print("%-16s %5d KB mp3" % (name, os.path.getsize(path) // 1024))

if failures:
    print("\nFAILED:")
    for f in failures:
        print("  " + f)
    sys.exit(1)
print("\nAll %d sound files passed." % len(FILES))

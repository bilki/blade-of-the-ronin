#!/usr/bin/env python3
"""Generates the game's sound effects into assets/audio/. No samples are used: everything is synthesised.

Run `python3 scripts/generate-audio.py`, then `python3 scripts/check-audio.py` to verify the result.
The sounds are designed for phone speakers, so the energy sits between roughly 400 Hz and 5 kHz, where small speakers work.
"""
import math
import os
import random
import struct
import wave

RATE = 44100
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "assets", "audio")
rng = random.Random(7)  # fixed seed: the same files every run


def n_samples(seconds):
    return int(RATE * seconds)


def noise(n):
    return [rng.uniform(-1.0, 1.0) for _ in range(n)]


def one_pole_lowpass(xs, cutoff):
    """Cutoff in Hz, or a function of the sample index."""
    out, y = [], 0.0
    for i, x in enumerate(xs):
        c = cutoff(i) if callable(cutoff) else cutoff
        a = 1.0 - math.exp(-2.0 * math.pi * c / RATE)
        y += a * (x - y)
        out.append(y)
    return out


def highpass(xs, cutoff):
    low = one_pole_lowpass(xs, cutoff)
    return [x - l for x, l in zip(xs, low)]


def bandpass(xs, low_cut, high_cut):
    return one_pole_lowpass(highpass(xs, low_cut), high_cut)


def sine(freq, n, phase=0.0):
    return [math.sin(2.0 * math.pi * freq * i / RATE + phase) for i in range(n)]


def env(n, attack, decay_time):
    """Fast attack, exponential decay. Times in seconds."""
    a = max(1, n_samples(attack))
    return [(i / a if i < a else math.exp(-(i - a) / (decay_time * RATE))) for i in range(n)]


def mix(*layers):
    n = max(len(l) for l in layers)
    return [sum(l[i] if i < len(l) else 0.0 for l in layers) for i in range(n)]


def scale(xs, g):
    return [x * g for x in xs]


def times(xs, ys):
    return [x * y for x, y in zip(xs, ys)]


def delay(xs, seconds):
    return [0.0] * n_samples(seconds) + xs


def fade_out(xs, seconds=0.004):
    f = n_samples(seconds)
    out = list(xs)
    for i in range(min(f, len(out))):
        out[len(out) - 1 - i] *= i / f
    return out


def finish(xs, peak=0.92):
    """Remove DC, soft-clip a little for punch, normalise to the given peak, and avoid a click at the end."""
    mean = sum(xs) / len(xs)
    xs = [x - mean for x in xs]
    m = max(abs(x) for x in xs) or 1.0
    xs = [math.tanh(1.6 * x / m) for x in xs]
    m = max(abs(x) for x in xs) or 1.0
    return fade_out([x / m * peak for x in xs])


def ring(freqs, n, decay, gains=None):
    gains = gains or [1.0] * len(freqs)
    return mix(*[scale(times(sine(f, n), env(n, 0.0005, decay)), g) for f, g in zip(freqs, gains)])


# --- the sounds ------------------------------------------------------------------------------


def strike_hit():
    n = n_samples(0.22)
    crack = times(highpass(noise(n), 1200), env(n, 0.0005, 0.018))
    clang = ring([1180, 1760, 2480, 3300], n, 0.07, [1.0, 0.7, 0.5, 0.3])
    body = times(sine(420, n), env(n, 0.0005, 0.03))
    return finish(mix(scale(crack, 1.0), scale(clang, 0.8), scale(body, 0.7)))


def strike_whiff():
    n = n_samples(0.2)
    shape = [math.sin(math.pi * i / n) ** 2 for i in range(n)]
    sweep = one_pole_lowpass(highpass(noise(n), 500), lambda i: 700 + 3800 * i / n)
    return finish(times(sweep, shape), peak=0.85)


def blocked():
    n = n_samples(0.14)
    knock = times(bandpass(noise(n), 300, 1800), env(n, 0.0007, 0.02))
    wood = times(sine(520, n), env(n, 0.0007, 0.03))
    tick = times(highpass(noise(n), 2500), env(n, 0.0005, 0.006))
    return finish(mix(knock, scale(wood, 0.9), scale(tick, 0.5)))


def parried():
    n = n_samples(0.4)
    crack = times(highpass(noise(n), 1500), env(n, 0.0005, 0.012))
    clang = ring([1400, 2100, 3150, 4200], n, 0.16, [1.0, 0.8, 0.6, 0.35])
    return finish(mix(scale(crack, 0.9), clang))


def step():
    n = n_samples(0.11)
    thud = times(bandpass(noise(n), 250, 1600), env(n, 0.001, 0.02))
    tap = times(sine(300, n), env(n, 0.001, 0.025))
    return finish(mix(thud, scale(tap, 0.8)), peak=0.8)


def guard():
    n = n_samples(0.07)
    first = mix(times(sine(760, n), env(n, 0.0005, 0.015)), scale(times(bandpass(noise(n), 800, 4000), env(n, 0.0005, 0.01)), 0.6))
    second = delay(mix(times(sine(980, n), env(n, 0.0005, 0.02)), scale(times(bandpass(noise(n), 800, 4000), env(n, 0.0005, 0.01)), 0.6)), 0.055)
    return finish(mix(first, second), peak=0.85)


def balance_broken():
    n = n_samples(0.28)
    freq = [560 - 340 * (i / n) for i in range(n)]
    phase, wobble = 0.0, []
    for i in range(n):
        phase += 2.0 * math.pi * freq[i] / RATE
        wobble.append(math.sin(phase + 0.8 * math.sin(2.0 * math.pi * 14 * i / RATE)))
    thump = times(bandpass(noise(n), 300, 2000), env(n, 0.001, 0.03))
    return finish(mix(times(wobble, env(n, 0.002, 0.12)), scale(thump, 0.8)))


def bell(freq, n, decay):
    return ring([freq, freq * 2.0, freq * 3.01], n, decay, [1.0, 0.35, 0.15])


def victory():
    notes = [659.25, 830.61, 987.77, 1318.51]  # E5 G#5 B5 E6: a rising major arpeggio
    n = n_samples(0.45)
    return finish(mix(*[delay(bell(f, n, 0.18), 0.1 * i) for i, f in enumerate(notes)]), peak=0.88)


def defeat():
    notes = [784.0, 659.25, 523.25]  # G5 E5 C5: a falling, sombre line, high enough for a phone speaker
    n = n_samples(0.55)
    layers = [delay(one_pole_lowpass(bell(f, n, 0.3), 3200), 0.19 * i) for i, f in enumerate(notes)]
    return finish(mix(*layers), peak=0.88)


def ui_click():
    n = n_samples(0.05)
    return finish(mix(times(sine(1500, n), env(n, 0.0005, 0.008)), scale(times(highpass(noise(n), 3000), env(n, 0.0005, 0.004)), 0.4)), peak=0.8)


SOUNDS = {
    "strike-hit": strike_hit,
    "strike-whiff": strike_whiff,
    "blocked": blocked,
    "parried": parried,
    "step": step,
    "guard": guard,
    "balance-broken": balance_broken,
    "victory": victory,
    "defeat": defeat,
    "ui-click": ui_click,
}


def write(name, samples):
    path = os.path.join(OUT, name + ".wav")
    with wave.open(path, "w") as f:
        f.setnchannels(1)
        f.setsampwidth(2)
        f.setframerate(RATE)
        f.writeframes(struct.pack("<%dh" % len(samples), *[int(max(-1.0, min(1.0, s)) * 32767) for s in samples]))
    return path


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    for name, make in SOUNDS.items():
        samples = make()
        write(name, samples)
        print("%-16s %4d ms" % (name, len(samples) * 1000 // RATE))

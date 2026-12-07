"""Create the short original Night Drive test tune; no third-party recording."""
import array
import math
import pathlib
import sys
import wave

RATE = 22050
step = 0.29
notes = [57, 64, 69, 72, 57, 64, 69, 74, 53, 60, 65, 69, 55, 62, 67, 71]
data = array.array("h")
for i in range(int(RATE * step * 64)):
    t = i / RATE
    beat = int(t / step)
    age = t - beat * step
    freq = 440 * 2 ** ((notes[beat % 16] - 69) / 12)
    env = min(age / 0.012, 1) * math.exp(-age * 13)
    bass = 440 * 2 ** ((notes[(beat // 4) * 4 % 16] - 93) / 12)
    value = env * (0.25 * math.sin(math.tau * freq * age)
                   + 0.07 * math.sin(math.tau * freq * 2 * age))
    value += 0.10 * min(age / 0.02, 1) * math.exp(-age * 5) * math.sin(math.tau * bass * age)
    fade = min(1, (RATE * step * 64 - i) / (RATE * 0.3))
    data.append(int(32767 * value * fade))
if sys.byteorder != "little":
    data.byteswap()
pathlib.Path(sys.argv[1]).parent.mkdir(parents=True, exist_ok=True)
with wave.open(sys.argv[1], "wb") as track:
    track.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
    track.writeframes(data.tobytes())

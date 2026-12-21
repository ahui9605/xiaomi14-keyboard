"""Replay the reference key offsets on a desktop, using only Python and the bundled weights."""
import hashlib
import math
from pathlib import Path
import struct


asset = Path(__file__).resolve().parents[2] / "app/src/main/assets/corrector/channel.mnn"
model = asset.read_bytes()
# Offsets below are specific to this FlatBuffer. Refuse to read another export.
if hashlib.sha256(model).hexdigest() != "901a351fcbecbcf57f985b1a99847ff341931317a5a281631c45a2f618cd4858":
    raise ValueError("Unexpected channel.mnn, check layer offsets before replay")


def vector(offset, size):
    assert struct.unpack_from("<I", model, offset)[0] == size
    return struct.unpack_from(f"<{size}f", model, offset + 4)


def predict(letter, x, y):
    features = [x, y] + [i == ord(letter) - ord("a") for i in range(26)]
    for offset, width in ((28036, 64), (10004, 64), (2312, 26)):
        bias = vector(offset, width)
        n = len(features)
        weights = vector(offset + 4 * (1 + width), n * width)
        logits = [b + sum(a * w for a, w in zip(features, weights[i*n:(i+1)*n]))
                  for i, b in enumerate(bias)]
        features = [max(z, 0) for z in logits]
    # Final BinaryOp multiplies logits by Const13 before softmax.
    scale, = vector(1532, 1)
    scores = [math.exp(scale * (z - max(logits))) for z in logits]
    return dict(zip("abcdefghijklmnopqrstuvwxyz", (s / sum(scores) for s in scores)))


if __name__ == "__main__":
    for dx, dy in [(0, 0), (-0.5, 0), (-54 / 120, 6 / 214)]:
        p = predict("s", dx, dy)
        print(f"{dx=:.6f} {dy=:.6f} s={p['s']:.8f} a={p['a']:.8f} d={p['d']:.8f}")
    gain = 12.715552 - 9.522959 + math.log(p["a"] / p["s"])
    print(f"reference {gain=:.6f}")
    assert abs(gain + 1.669936) < 0.00001
    for letter, expected in {"s": .710466, "a": .005493, "d": .006774}.items():
        assert abs(p[letter] - expected) < .000001

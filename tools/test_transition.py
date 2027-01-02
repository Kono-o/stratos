import tempfile
import unittest
import wave
from pathlib import Path

from check_transition import FRAMES, generate, separation


class TransitionTest(unittest.TestCase):
    def test_aligned_and_delayed_playback(self):
        with tempfile.TemporaryDirectory() as tmp:
            generate(Path(tmp))
            chunks = []
            for path in sorted(Path(tmp).glob("*.wav")):
                with wave.open(str(path)) as source:
                    chunks.append(source.readframes(FRAMES))
            for frames in (0, 1, 4800):
                self.assertEqual(separation(bytes(32) + bytes(frames * 4).join(chunks)), frames)
            for data in (chunks[0], chunks[0][:-4] + chunks[1], b"".join(chunks * 2)):
                with self.assertRaises(ValueError):
                    separation(data)


if __name__ == "__main__":
    unittest.main()

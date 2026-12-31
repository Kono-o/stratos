import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).parents[1] / "api"))
from resolve import Refused, first_track, is_open, resolve  # noqa: E402

OPEN = {"title": "Song", "uploader": "Ann", "license": "Creative Commons Attribution 4.0", "url": "https://cdn.example/a.mp3"}


class ResolveTest(unittest.TestCase):
    def refuse(self, status, link="https://example.com/a", **change):
        with self.assertRaises(Refused) as caught:
            resolve(link, lambda _: {**OPEN, **change})
        self.assertEqual(caught.exception.status, status)

    def test_open_licences(self):
        for text in ["cc-by", "CC0", "cc-by-nc-sa", "http://creativecommons.org/licenses/by/4.0/", "Public Domain"]:
            self.assertTrue(is_open(text), text)
        for text in [None, "", "all-rights-reserved", "Standard YouTube License", "no-rights-reserved?", 7]:
            self.assertFalse(is_open(text), text)

    def test_returns_open_recordings(self):
        found = resolve("https://example.com/a", lambda _: OPEN)
        self.assertEqual((found["title"], found["artist"], found["stream"]), ("Song", "Ann", OPEN["url"]))
        self.assertEqual(found["duration"], None)
        self.assertEqual(found["page"], "https://example.com/a")

    def test_refuses_everything_else(self):
        self.refuse(403, license=None)
        self.refuse(403, license="All rights reserved")
        self.refuse(422, url="http://cdn.example/a.mp3")
        self.refuse(422, url="https://cdn.example/a?ip=1.2.3.4")

    def test_lookup_failures_become_readable_refusals(self):
        def failing(error):
            def find(_):
                raise error
            return find

        for error in [RuntimeError("boom"), OSError("offline"), ValueError("bad data")]:
            with self.assertRaises(Refused) as caught:
                resolve("https://example.com/a", failing(error))
            self.assertEqual(caught.exception.status, 422)
        with self.assertRaises(Refused) as caught:
            resolve("https://example.com/a", lambda _: None)
        self.assertEqual(caught.exception.status, 422)

    def test_records_are_sanitised(self):
        found = resolve(
            "https://example.com/a",
            lambda _: {**OPEN, "track": "  Song  ", "duration": -3, "webpage_url": 42, "thumbnail": 7},
        )
        self.assertEqual((found["title"], found["page"], found["art"], found["duration"]), ("Song", "https://example.com/a", None, None))

    def test_a_release_licence_covers_its_tracks_only_on_the_internet_archive(self):
        def release(site, **track):
            return first_track({"extractor_key": site, "license": "cc-by", "entries": [track]}).get("license")

        self.assertEqual(release("ArchiveOrg"), "cc-by")
        self.assertEqual(release("ArchiveOrg", license="All rights reserved"), "All rights reserved")
        self.assertIsNone(release("Other"))
        self.assertEqual(first_track({"extractor_key": "ArchiveOrg", "license": "cc-by", "entries": []}).get("license"), "cc-by")
        self.assertEqual(first_track({"entries": {"license": "cc-by", "url": "https://x"}}).get("url"), "https://x")
        self.assertEqual(first_track(None), {})

    def test_refuses_odd_links(self):
        for link in ["http://example.com", "file:///etc/passwd", "https://u:p@example.com", "", None, 7]:
            self.refuse(400, link=link)


if __name__ == "__main__":
    unittest.main()

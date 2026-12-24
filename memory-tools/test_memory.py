import tempfile
from datetime import date,datetime
from pathlib import Path
import unittest
import nolee_memory as m


class MemoryTests(unittest.TestCase):
    def test_overlap(self):
        day = date(2026,3,4)
        def hit(start, end, lo=840, hi=1020):
            return m.overlaps(datetime.fromisoformat(start),datetime.fromisoformat(end),day,day,lo,hi)
        self.assertTrue(hit("2026-03-04T13:30","2026-03-04T14:30"))
        self.assertFalse(hit("2026-03-04T13:30","2026-03-04T14:00"))
        self.assertFalse(hit("2026-03-04T17:00","2026-03-04T18:00"))
        self.assertTrue(hit("2026-03-03T23:59","2026-03-04T00:03",0,8))
        self.assertTrue(hit("2026-03-05T01:00","2026-03-05T01:03",1320,120))
        self.assertFalse(hit("2026-03-04T01:00","2026-03-04T01:03",1320,120))

    def test_corrected_folder_and_legacy_end(self):
        with tempfile.TemporaryDirectory() as td:
            d=Path(td)/"work"
            d.mkdir()
            path=d/"2026-03-04T13-30-00-acde1234.md"
            note='---\nfolder: "ambient"\nambient: "announcement"\n---\n# Train\n## Transcript\n[2026-03-04 14:03:01] Speaker 1: Test'
            path.write_text(note,encoding="utf8")
            s=m.Session(path)
            self.assertEqual(s.folder,"ambient")
            self.assertEqual(s.ambient,["announcement"])
            self.assertEqual(s.end.hour,14)
            path.write_text(note.replace("folder:",'ended_at: "2026-03-04T15:22:01"\nfolder:'),encoding="utf8")
            self.assertEqual(m.Session(path).end.hour,15)


if __name__=="__main__":
    unittest.main()

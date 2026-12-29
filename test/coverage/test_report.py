import tempfile
import unittest
from pathlib import Path

from report import is_source, summarize, traced


class Coverage(unittest.TestCase):
    def setUp(self):
        self.a = Path("one.ts")
        self.b = Path("two.blood")

    def test_exact_floor_across_unequal_files(self):
        passed, _ = summarize({self.a, self.b}, [(self.a, 98, 98), (self.b, 0, 2)])
        self.assertTrue(passed)

    def test_no_rounding_up(self):
        passed, _ = summarize({self.a}, [(self.a, 97999, 100000)])
        self.assertFalse(passed)

    def test_missing_source_blocks_a_perfect_subset(self):
        passed, summary = summarize({self.a, self.b}, [(self.a, 3, 3)])
        self.assertFalse(passed)
        self.assertIn("two.blood", summary)
        self.assertIn("Measured subset", summary)

    def test_empty_coverage_fails(self):
        self.assertFalse(summarize(set(), [])[0])
        self.assertFalse(summarize({self.a}, [(self.a, 0, 0)])[0])

    def test_reject_invalid_records(self):
        for records in (
            [(self.a, 2, 1)],
            [(self.a, -1, 1)],
            [(self.b, 1, 1)],
            [(self.a, 1, 1), (self.a, 1, 1)],
        ):
            with self.assertRaises(ValueError):
                summarize({self.a}, records)

    def test_inventory_includes_new_sources(self):
        for path in [
            "desktop/main.blood",
            "nightglass/companion/src/main.rs",
            "src/new.language",
            "build.sh",
        ]:
            self.assertTrue(is_source(Path(path)), path)
        for path in [
            "test/tv.cjs",
            "android/tv/src/test/java/Unit.java",
            "lab/native/test_native.py",
        ]:
            self.assertFalse(is_source(Path(path)), path)

    def test_trace_counts_distinct_lines_and_requires_real_records(self):
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "cobertura.xml"
            template = '<class filename="pair.blood"><lines>{}</lines></class>'
            first = '<line number="3" hits="8"/>'
            second = '<line number="5" hits="0"/>'
            report.write_text(template.format(first + second))
            self.assertEqual(
                list(traced(report, Path("desktop"))),
                [(Path("desktop/pair.blood"), 1, 2)],
            )
            for invalid in ["", first + first, '<line number="3" hits="-1"/>']:
                report.write_text(template.format(invalid))
                with self.assertRaises(ValueError):
                    list(traced(report, Path("desktop")))

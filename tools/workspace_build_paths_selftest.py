"""Path lifecycle regression only: no Java, Gradle or installed data."""
from pathlib import Path
import tempfile
import unittest

from workspace_build_paths import contained, new_output, publish_harness_classes


class WorkspaceOutputTests(unittest.TestCase):
    def test_runs_are_empty_unique_and_old_classes_are_not_merged(self):
        with tempfile.TemporaryDirectory(prefix="orderguard-build-paths-") as temporary:
            project = Path(temporary)
            first = new_output(project)
            old = project / "build/classes/java/main/sort/Old.class"
            old.parent.mkdir(parents=True)
            old.write_bytes(b"previous compile")
            (first / "classes").mkdir()
            (first / "classes/New.class").write_bytes(b"new compile")
            second = new_output(project)
            self.assertNotEqual(first, second)
            self.assertEqual(list(second.iterdir()), [])
            destination = publish_harness_classes(project, first / "classes", first)
            self.assertEqual(sorted(path.name for path in destination.rglob("*.class")), ["New.class"])
            self.assertEqual((first / "previous-harness-classes/sort/Old.class").read_bytes(), b"previous compile")
            self.assertEqual((first / "classes/New.class").read_bytes(), b"new compile")

    def test_output_outside_build_is_rejected_before_a_move(self):
        with tempfile.TemporaryDirectory(prefix="orderguard-build-paths-") as temporary:
            project = Path(temporary)
            with self.assertRaises(ValueError):
                contained(project / "outside", project / "build")
            with self.assertRaises(ValueError):
                contained(project / "build", project / "build")


if __name__ == "__main__":
    unittest.main(verbosity=2)

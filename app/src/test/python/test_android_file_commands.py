import unittest

from freefall.commands import Command, Rejected, parse_line


class AndroidFileCommandTests(unittest.TestCase):
    def test_duplicates_accepts_optional_relative_folder(self):
        parsed = parse_line('file duplicates "Course Notes"')
        self.assertIsInstance(parsed, Command)
        self.assertEqual(parsed.args, {"op": "duplicates", "path": "Course Notes"})

    def test_organize_defaults_to_approved_root(self):
        parsed = parse_line("file organize")
        self.assertIsInstance(parsed, Command)
        self.assertEqual(parsed.args, {"op": "organize", "path": ""})

    def test_undo_has_no_user_supplied_path(self):
        parsed = parse_line("file undo")
        self.assertIsInstance(parsed, Command)
        self.assertEqual(parsed.args, {"op": "undo"})

    def test_traversal_and_hidden_paths_are_rejected(self):
        self.assertIsInstance(parse_line('file read "../private.txt"'), Rejected)
        self.assertIsInstance(parse_line('file read ".env"'), Rejected)

    def test_create_never_accepts_oversized_payload(self):
        parsed = parse_line('file create "note.txt" "' + ("x" * 32769) + '"')
        self.assertIsInstance(parsed, Rejected)

    def test_existing_operations_still_parse(self):
        parsed = parse_line('file create "note.md" "hello\\nworld"')
        self.assertIsInstance(parsed, Command)
        self.assertEqual(parsed.args["content"], "hello\nworld")


if __name__ == "__main__":
    unittest.main()

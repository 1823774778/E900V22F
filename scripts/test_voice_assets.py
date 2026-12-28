"""Keep the on-device models intact on both Windows and Linux checkouts."""
import hashlib
import string
import tempfile
import unittest
from pathlib import Path

import build_spell_model as spelling


def digest(root):
    result = hashlib.sha256()
    for path in sorted((p for p in root.rglob('*') if p.is_file()), key=lambda p: p.relative_to(root).as_posix()):
        result.update(path.relative_to(root).as_posix().encode('utf8') + b'\0')
        with path.open('rb') as stream:
            result.update(hashlib.file_digest(stream, 'sha256').digest())
    return result.hexdigest()


class VoiceAssetsTest(unittest.TestCase):
    def test_on_device_models(self):
        self.assertEqual(digest(spelling.DEST), 'f56ee060df2d655f1e1b8947e60eedb7ad9ffaf27e36598d3ac8dcf25ddbccb3')
        self.assertEqual(digest(spelling.DEST.parent / 'model-cn'), 'a313b87cc3c904138a1830886dcc6b6cdcbbd21c7f95edb72b8d6b751fad03cc')

    def test_spelling_graph(self):
        for path, content in spelling.grammar().items():
            self.assertEqual((spelling.DEST / path).read_bytes(), content)
        self.assertEqual(len(set(spelling.IDS)), len(spelling.TOKENS))
        self.assertTrue(all(i > 0 for i in spelling.IDS))
        self.assertTrue(set(string.ascii_lowercase).issubset(spelling.TOKENS))
        self.assertTrue(set('zero one two three four five six seven eight nine [unk]'.split()).issubset(spelling.TOKENS))

    def test_reject_other_archive_before_writing(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'model.zip'
            path.write_bytes(b'other model')
            dest = Path(tmp) / 'output'
            with self.assertRaises(ValueError):
                spelling.build(path, dest)
            self.assertFalse(dest.exists())


if __name__ == '__main__':
    unittest.main()

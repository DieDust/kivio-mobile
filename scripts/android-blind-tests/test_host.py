"""Synthetic parser checks. No Android, network, model, account or real export required."""
import base64
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from check import check, create, parse, read, validate


class HostCases:
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name) / ("e" * 24)
        self.ids = [hashlib.sha256(f"{self.root.name}.{i}".encode()).hexdigest()[:12]
                    for i in range(5 if self.suite == "blind" else 3)]
        fingerprint = hashlib.sha256()
        (self.root / "wire").mkdir(parents=True)
        for i, key in enumerate(self.ids):
            direct = self.suite == "blind" and i == 0
            if self.suite == "interactive":
                frame = hashlib.sha256(key.encode()).digest()
                create(self.root / "wire" / (key + "-frame.json"),
                       {"sha256": frame.hex(), "width": 720, "height": 800})
                fingerprint.update(key.encode())
                fingerprint.update(frame)
            for image in ([True] if direct else [False, True]):
                task = self.root / ("followup" if image and not direct else "public") / key
                task.mkdir(parents=True)
                state = {"recipient": "示例", "size": [720, 800],
                         "ocr": [] if direct else [["示例", 110, 237, 240, 312]]}
                create(task / "messages.json", {"system": "test", "user": state})
                data = json.dumps(state, ensure_ascii=False)
                if image:
                    # Opaque bytes exercise equality only. The actual Android
                    # fixture independently checks decoded JPEG geometry.
                    sample = b"\xff\xd8host test\xff\xd9"
                    (task / "image.jpg").write_bytes(sample)
                    url = "data:image/jpeg;base64," + base64.b64encode(sample).decode()
                    data = [{"type": "text", "text": data}, {"type": "image_url", "image_url": {"url": url}}]
                wire = self.root / "wire" / (key + ("-image.json" if image else "-text.json"))
                create(wire, {"model": "local", "stream": False,
                              "messages": [{"role": "system", "content": "test"},
                                           {"role": "user", "content": data}]})
                fingerprint.update(key.encode())
                fingerprint.update(bytes([int(image)]))
                fingerprint.update(hashlib.sha256(wire.read_bytes()).digest())
        self.vector = ["a" * 64, "b" * 64, fingerprint.hexdigest()]

    def export(self):
        return check(self.suite, "export", self.root, *self.vector)

    def replies(self):
        self.export()
        first = {key: {"type": "unknown"} for key in self.ids}
        first[self.ids[2]] = {"type": "look"}
        first[self.ids[1]] = "模型原文\n"
        extra = {self.ids[2]: {"type": "unknown"}}
        for name, data in [("responses", first), ("followups", extra)]:
            (self.root / (name + ".json")).write_text(json.dumps(data), encoding="utf-8")
        return first, extra

    def replay(self):
        return check(self.suite, "replay", self.root, *self.vector)

    def test_verifies_all_wire_bytes(self):
        ids, sig, files = validate(self.suite, self.root)
        self.assertEqual(ids, sorted(self.ids))
        self.assertEqual(sig, self.vector[-1])
        self.assertEqual(len(files), 23 if self.suite == "blind" else 18)

    def test_rejects_substituted_jpeg(self):
        (self.root / "followup" / self.ids[1] / "image.jpg").write_bytes(b"changed")
        with self.assertRaises(ValueError):
            self.export()

    def test_rejects_substituted_prompt(self):
        (self.root / "public" / self.ids[2] / "messages.json").write_text("{}")
        with self.assertRaises(ValueError):
            self.export()

    def test_rejects_extra_files(self):
        (self.root / "public" / self.ids[1] / "key.json").write_text("{}")
        with self.assertRaises(ValueError):
            self.export()

    def test_rejects_unexpected_followup(self):
        (self.root / "followup" / "extra").mkdir()
        with self.assertRaises(ValueError):
            self.export()

    def test_rejects_duplicate_or_invalid_json(self):
        for raw in ('{"id":{},"id":{}}', '{"value":NaN}', '{"value":Infinity}'):
            with self.assertRaises(ValueError):
                parse(raw)

    def test_encodes_unmodified_answers(self):
        first, extra = self.replies()
        raw = self.replay()
        decoded = parse(base64.urlsafe_b64decode(raw + "=" * (-len(raw) % 4)))
        self.assertEqual(decoded["first"], first)
        self.assertEqual(decoded["extra"], extra)
        if self.suite == "blind":
            self.assertNotIn("expected", decoded)
            return
        for key in self.ids:
            self.assertEqual(decoded["expected"][key]["frame"], hashlib.sha256(key.encode()).hexdigest())
            for mode in ("text", "image"):
                data = (self.root / "wire" / (key + "-" + mode + ".json")).read_bytes()
                self.assertEqual(decoded["expected"][key][mode], hashlib.sha256(data).hexdigest())

    def test_rejects_missing_reply(self):
        self.export()
        with self.assertRaises(ValueError):
            self.replay()

    def test_rejects_oversized_reply(self):
        first, _ = self.replies()
        first[self.ids[0]] = "长" * 683
        (self.root / "responses.json").write_text(json.dumps(first))
        with self.assertRaises(ValueError):
            self.replay()

    def test_rejects_wrong_run(self):
        self.root = self.root.rename(self.root.with_name("f" * 24))
        with self.assertRaises(ValueError):
            self.export()

    def test_rejects_changes_to_release_fixture_or_request_hash(self):
        self.replies()
        for i in range(3):
            old, self.vector[i] = self.vector[i], "c" * 64
            with self.assertRaises(ValueError):
                self.replay()
            self.vector[i] = old

    def test_does_not_replace_existing_answers(self):
        first, _ = self.replies()
        with self.assertRaises(FileExistsError):
            self.export()
        self.assertEqual(first, read(self.root / "responses.json"))

    def test_rejects_image_on_text_only_question(self):
        (self.root / "public" / self.ids[1] / "image.jpg").write_bytes(b"unexpected")
        with self.assertRaises(ValueError):
            self.export()


class Blind(HostCases, unittest.TestCase):
    suite = "blind"

    def test_rejects_second_image_after_direct_image(self):
        self.replies()
        (self.root / "followups.json").write_text(json.dumps({self.ids[0]: {"type": "unknown"}}))
        with self.assertRaises(ValueError):
            self.replay()


class Interactive(HostCases, unittest.TestCase):
    suite = "interactive"

    def test_frame_changes_break_export_digest(self):
        path = self.root / "wire" / (self.ids[0] + "-frame.json")
        data = read(path)
        data["sha256"] = "f" * 64
        path.write_text(json.dumps(data))
        with self.assertRaises(ValueError):
            self.export()

    def test_rejects_changed_frame_geometry(self):
        path = self.root / "wire" / (self.ids[1] + "-frame.json")
        data = read(path)
        data["height"] = 640
        path.write_text(json.dumps(data))
        with self.assertRaises(ValueError):
            self.export()


if __name__ == "__main__":
    unittest.main()

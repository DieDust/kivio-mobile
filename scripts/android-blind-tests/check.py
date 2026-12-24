"""Verify offline blind test artifacts and prepare the bounded replay envelope."""
import base64
import hashlib
import json
import re
import sys
from pathlib import Path

COUNTS = {"blind": 5, "interactive": 3}


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def unique(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "Repeated JSON field")
        result[key] = value
    return result


def invalid_number(value):
    raise ValueError(f"Invalid JSON number {value}")


def parse(raw):
    return json.loads(raw, object_pairs_hook=unique, parse_constant=invalid_number)


def plain(path):
    require(not path.is_symlink() and not getattr(path, "is_junction", lambda: False)(),
            "Links are not allowed in a test export")
    return path


def read(path):
    return parse(plain(path).read_text(encoding="utf-8-sig"))


def create(path, value):
    # A repeat export must not overwrite a previous run or supplied answers.
    with path.open("x", encoding="utf-8") as stream:
        json.dump(value, stream, ensure_ascii=False, allow_nan=False, indent=2)
        stream.write("\n")


def digest(path):
    return hashlib.sha256(plain(path).read_bytes()).hexdigest()


def inspect_parts(data, task, image):
    if not image:
        require(isinstance(data, str), "Expected text only")
        return parse(data)
    require(isinstance(data, list) and len(data) == 2, "Expected exactly two content parts")
    text, picture = data
    require(set(text) == {"type", "text"} and text["type"] == "text" and
            set(picture) == {"type", "image_url"} and picture["type"] == "image_url" and
            set(picture["image_url"]) == {"url"}, "Invalid image request")
    prefix = "data:image/jpeg;base64,"
    url = picture["image_url"]["url"]
    require(url.startswith(prefix), "Expected an inline JPEG")
    raw = base64.b64decode(url[len(prefix):], validate=True)
    require(raw.startswith(b"\xff\xd8") and raw.endswith(b"\xff\xd9") and
            raw == plain(task / "image.jpg").read_bytes(), "JPEG differs from the model request")
    return parse(text["text"])


def inspect_wire(wire, task, image, size):
    payload = read(wire)
    require(set(payload) == {"model", "stream", "messages"} and payload["model"] == "local"
            and payload["stream"] is False, "Unexpected request envelope")
    system, user = payload["messages"]
    require(system["role"] == "system" and user["role"] == "user" and
            set(system) == set(user) == {"role", "content"}, "Unexpected message roles")
    state = inspect_parts(user["content"], task, image)
    require(set(state) == {"recipient", "size", "ocr"} and state["size"] == size
            and isinstance(state["recipient"], str) and state["recipient"].strip()
            and isinstance(state["ocr"], list), "Unexpected observation metadata")
    for row in state["ocr"]:
        require(isinstance(row, list) and len(row) == 5 and isinstance(row[0], str)
                and all(type(n) is int for n in row[1:]) and 0 <= row[1] < row[3] <= size[0]
                and 0 <= row[2] < row[4] <= size[1], "Invalid OCR geometry")
    require(read(task / "messages.json") == {"system": system["content"], "user": state},
            "Readable prompt differs from original payload")
    return state


def ids_for(suite, folder):
    require(re.fullmatch("[0-9a-f]{24}", folder.name), "Invalid run directory")
    return [hashlib.sha256(f"{folder.name}.{i}".encode()).hexdigest()[:12] for i in range(COUNTS[suite])]


def children(path):
    return {plain(item).name for item in plain(path).iterdir()}


def validate(suite, folder):
    ordered = ids_for(suite, folder)
    require(children(folder / "public") == set(ordered), "Unexpected public case IDs")
    followups = children(folder / "followup")
    wire_files = children(folder / "wire")
    direct = {key for key in ordered if "image.jpg" in children(folder / "public" / key)}
    require(len(direct) == (1 if suite == "blind" else 0), "Wrong number of direct image requests")
    require(followups == set(ordered) - direct, "Unexpected reserved image IDs")
    expected = set()
    signature = hashlib.sha256()
    files = {}
    for key in ordered:
        size = [720, 800]
        if suite == "interactive":
            path = folder / "wire" / (key + "-frame.json")
            expected.add(path.name)
            frame = read(path)
            size = [frame["width"], frame["height"]]
            require(set(frame) == {"sha256", "width", "height"} and re.fullmatch("[a-f0-9]{64}", frame["sha256"])
                    and all(type(n) is int and n >= 32 for n in size), "Invalid crop fingerprint")
            signature.update(key.encode())
            signature.update(bytes.fromhex(frame["sha256"]))
            files[path.relative_to(folder).as_posix()] = digest(path)
        previous = None
        for image in ([True] if key in direct else [False, True]):
            task = folder / ("followup" if image and key not in direct else "public") / key
            required = {"messages.json", "image.jpg"} if image else {"messages.json"}
            require(children(task) == required, "Unexpected task files")
            wire = folder / "wire" / (key + ("-image.json" if image else "-text.json"))
            expected.add(wire.name)
            state = inspect_wire(wire, task, image, size)
            require(bool(state["ocr"]) == (key not in direct), "Missing or unexpected OCR")
            require(previous is None or previous == state, "Different text and image observations")
            previous = state
            for name in required:
                path = task / name
                files[path.relative_to(folder).as_posix()] = digest(path)
            value = digest(wire)
            files[wire.relative_to(folder).as_posix()] = value
            signature.update(key.encode())
            signature.update(bytes([int(image)]))
            signature.update(bytes.fromhex(value))
    require(expected == wire_files, "Unexpected wire files")
    return sorted(ordered), signature.hexdigest(), files


def encode(suite, folder, ids, files):
    first, extra = read(folder / "responses.json"), read(folder / "followups.json")
    require(isinstance(first, dict) and sorted(first) == ids and isinstance(extra, dict),
            "Expected exactly one first-round reply for every task")
    require(set(extra) <= children(folder / "followup"), "Unexpected followup ID")
    for key, value in list(first.items()) + list(extra.items()):
        require(isinstance(value, dict) or isinstance(value, str) and value.strip(), "Missing reply for " + key)
        original = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False, separators=(",", ":"))
        require(len(original.encode()) <= 2048, "Oversized reply for " + key)
    batch = {"first": first, "extra": extra}
    if suite == "interactive":
        batch["expected"] = {
            key: {
                "frame": read(folder / "wire" / (key + "-frame.json"))["sha256"],
                "text": files[f"wire/{key}-text.json"],
                "image": files[f"wire/{key}-image.json"],
            } for key in ids
        }
    raw = json.dumps(batch, ensure_ascii=False, allow_nan=False, separators=(",", ":")).encode()
    encoded = base64.urlsafe_b64encode(raw).decode().rstrip("=")
    require(len(encoded) <= 18000, "Reply file too large")
    return encoded


def check(suite, mode, folder, release, fixture, signature):
    require(all(re.fullmatch("[0-9a-fA-F]{64}", x) for x in (release, fixture, signature)), "Invalid SHA-256")
    ids, calculated, files = validate(suite, plain(folder))
    require(calculated == signature, "Request digest disagrees with the release exchange")
    meta = {"suite": suite, "release": release, "fixture": fixture, "requests": signature, "files": files}
    if mode == "export":
        create(folder / "meta.json", meta)
        create(folder / "responses.json", {key: None for key in ids})
        create(folder / "followups.json", {})
        return f"Verified {len(ids)} public tasks and {len(children(folder / 'followup'))} reserved image requests."
    require(mode == "replay", "Expected export or replay")
    require(read(folder / "meta.json") == meta, "Release, test fixture or export changed")
    return encode(suite, folder, ids, files)


if __name__ == "__main__":
    suite, mode, path, release, fixture, signature = sys.argv[1:]
    print(check(suite, mode, Path(path), release, fixture, signature))

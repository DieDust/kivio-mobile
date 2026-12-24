"""Extract only named effort levels from the pinned Kivio model database."""
import json
import pathlib
import urllib.request

REVISION = "de7866fc55e1dba6e4508eea2bc57a96d52efcce"
URL = f"https://raw.githubusercontent.com/kivio-app/kivio-models/{REVISION}/v1/modelDatabase.json"
OUTPUT = pathlib.Path(__file__).resolve().parents[1] / "modules/kivio-agent/android/src/main/resources/kivio-efforts.json"


def extract(data):
    assert data["_meta"]["schemaVersion"] == 1
    groups = {}
    for model, entry in sorted(data.items()):
        efforts = entry.get("reasoningEfforts")
        if not efforts or entry.get("capabilities", {}).get("reasoning") is False:
            continue
        assert all(isinstance(level, str) and level.isascii() and level.isalnum() for level in efforts)
        groups.setdefault(tuple(efforts), []).append(model)
    return {
        "source": URL,
        "version": data["_meta"]["version"],
        "groups": [{"values": list(values), "models": ids} for values, ids in groups.items()],
    }


if __name__ == "__main__":
    with urllib.request.urlopen(URL, timeout=20) as response:
        catalog = extract(json.load(response))
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_text(json.dumps(catalog, indent=2) + "\n", encoding="utf-8", newline="\n")

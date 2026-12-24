"""Append verified, unmodified offline weights and notices before zipalign + signing."""
import argparse
import hashlib
import pathlib
import shutil
import urllib.request
import zipfile

BASE = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/"
SHA = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"


def fetched(directory, filename, remote):
    path = directory / filename
    if not path.is_file():
        tmp = path.with_suffix(".partial")
        with urllib.request.urlopen(BASE + remote, timeout=120) as src, tmp.open("wb") as out:
            shutil.copyfileobj(src, out)
        tmp.replace(path)
    return path


def package():
    parser = argparse.ArgumentParser()
    for arg in ["cache", "unsigned", "out"]:
        parser.add_argument(arg, type=pathlib.Path)
    args = parser.parse_args()
    model = fetched(args.cache, "phone.gguf", "qwen2.5-0.5b-instruct-q4_k_m.gguf")
    license_file = fetched(args.cache, "Qwen-LICENSE", "LICENSE")
    with model.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != SHA:
            raise ValueError("Unexpected Qwen model")
    shutil.copyfile(args.unsigned, args.out)
    with zipfile.ZipFile(args.out, "a", compression=zipfile.ZIP_STORED) as apk:
        if "assets/kivio-qwen.gguf" in apk.namelist():
            raise ValueError("Weights already present")
        apk.write(model, "assets/kivio-qwen.gguf")
        apk.write(license_file, "assets/notices/Qwen-LICENSE")
        apk.write(args.cache / "llama.cpp-b6500" / "LICENSE", "assets/notices/llama.cpp-LICENSE")
        apk.writestr("assets/notices/models.txt", "Qwen2.5-0.5B-Instruct Q4_K_M (Qwen Team)\n" + BASE +
                     "\nllama.cpp b6500 https://github.com/ggml-org/llama.cpp\n")


if __name__ == "__main__":
    package()

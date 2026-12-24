"""Prepare a self-contained Alpine x86 guest. No host mounts, host shell or remote relay."""
import argparse, gzip, hashlib, io, json, pathlib, shutil, stat, tarfile, urllib.request
from pathlib import Path

cli = argparse.ArgumentParser()
cli.add_argument("cache", type=Path)
args = cli.parse_args()
cache = args.cache.resolve()
cache.mkdir(parents=True, exist_ok=True)
base = "https://cdn.alpinelinux.org/alpine/v3.22/"
dest = Path(__file__).resolve().parents[1] / "modules/kivio-agent/android/build-linux/assets/kivio-linux"
dest.mkdir(parents=True, exist_ok=True)

def get(name, url, sha):
    p = cache / name
    if not p.is_file():
        with urllib.request.urlopen(url,timeout=120) as src, p.open("wb") as out:
            shutil.copyfileobj(src,out)
    if hashlib.sha256(p.read_bytes()).hexdigest() != sha.lower():
        raise ValueError("Bad checksum for " + name)
    return p

emulator = get("v86.tgz","https://registry.npmjs.org/v86/-/v86-0.5.494.tgz","DCA62CE13EED80CB3733251103C3770D3EF6E778BDFF73CDE429B885EFEF95D4")
with tarfile.open(emulator) as src:
    for item in ["build/v86.wasm","build/libv86.js","LICENSE"]:
        (dest / Path(item).name).write_bytes(src.extractfile("package/"+item).read())
    for f in ["build/libv86.mjs","package.json"]:
        target=cache/"package"/f
        target.parent.mkdir(exist_ok=True,parents=True)
        target.write_bytes(src.extractfile("package/"+f).read())
for name, sha in {"seabios.bin":"73E3F359102E3A9982C35FCE98EB7CD08F18303AC7F1BA6EBFBE6CDC1C244D98",
                  "vgabios.bin":"A4BC0D80CC3CA028C73DAFA8FEE396B8D054CE87EBD8ABFBD31B06B437607880"}.items():
    get(name,"https://raw.githubusercontent.com/copy/v86/3d290f2/bios/"+name,sha)
kernel = get("kernel.apk",base+"main/x86/linux-virt-6.12.122-r0.apk","31584022e5d32876567790b1de3bf95833dd6ae4125f6e817a5ab42e622208d8")
with tarfile.open(kernel,"r:gz",ignore_zeros=True) as src:
    data=src.extractfile("boot/vmlinuz-virt").read()
    if hashlib.sha256(data).hexdigest() != "6c637af4fb6a3b92ca40976803e2c662926d77a78c93d709da1308253719573b":
        raise ValueError("Kernel checksum mismatch")
    (cache/"vmlinuz").write_bytes(data)

root = get("alpine.tar.gz",base+"releases/x86/alpine-minirootfs-3.22.8-x86.tar.gz","8e30123124a53fde96125d4c45818f1c20adfcc32c7de7bfb0e3bc7c1b4d8f6e")
libs = json.loads(Path(__file__).with_name("phone-linux-lock.json").read_text())
archive = io.BytesIO()
def entry(path, mode, content=b"", uid=0, gid=0, rdev=(0,0)):
    key = path.encode()+b"\0"
    fields=[archive.tell()+1,mode,uid,gid,1,0,len(content),0,0,*rdev,len(key),0]
    archive.write(b"070701"+"".join("%08x"%n for n in fields).encode()+key)
    archive.write(b"\0"*(-archive.tell()%4))
    archive.write(content)
    archive.write(b"\0"*(-archive.tell()%4))

with tarfile.open(root) as tar:
    for info in tar:
        path=info.name.removeprefix("./")
        if path in ("",".","dev/console"): continue
        if info.isdir(): entry(path,stat.S_IFDIR|info.mode,uid=info.uid,gid=info.gid)
        elif info.issym(): entry(path,stat.S_IFLNK|info.mode,info.linkname.encode())
        elif info.isfile() or info.islnk():
            entry(path,stat.S_IFREG|info.mode,tar.extractfile(info).read(),info.uid,info.gid)
entry("dev/console",stat.S_IFCHR|0o600,rdev=(5,1))
entry("pkgs",0o40755)
for name,sha in libs.items():
    entry("pkgs/"+name,0o100644,get(name,base+"main/x86/"+name,sha).read_bytes())
entry("init",0o100755,b"""#!/bin/sh
export PATH=/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin HOME=/root TERM=xterm-256color
mount -t devtmpfs devtmpfs /dev
mkdir -p /dev/pts /dev/shm
mount -t devpts devpts /dev/pts
mount -t proc proc /proc
mount -t sysfs sysfs /sys
mount -t tmpfs tmpfs /run
mount -t tmpfs tmpfs /dev/shm
ln -s /proc/self/fd /dev/fd
hostname kivio
ip link set lo up
mkdir -p /root/work
cd /root/work
apk add --no-network --force-non-repository /pkgs/*.apk || exec /bin/sh
rm -f /pkgs/*.apk
echo 'KIVIO_OK'
while :; do
  setsid -c /bin/bash -i </dev/ttyS0 >/dev/ttyS0 2>&1
done
""")
entry("TRAILER!!!",0)
(cache/"initrd.gz").write_bytes(gzip.compress(archive.getvalue(),compresslevel=1,mtime=0))
xterm = Path(__file__).resolve().parents[1]/"node_modules/@xterm"
for name in ["xterm/lib/xterm.js","xterm/css/xterm.css","addon-fit/lib/addon-fit.js","xterm/LICENSE","addon-fit/LICENSE"]:
    shutil.copyfile(xterm/name, dest/(name.replace("/", "-") if name.endswith("LICENSE") else Path(name).name))
print(cache, dest)

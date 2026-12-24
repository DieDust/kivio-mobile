# Kivio Direct for Windows

Kivio Direct puts a native pairing window next to a running Windows Kivio desktop. The Android Local client can then use the desktop's workspace API, event stream, files, changes and terminal over the same private network. Kivio Link remains available independently.

## Pair a phone

1. Open Kivio desktop. Start `kivio-direct.exe` as the same Windows user. Leave this window open while using the direct connection. It can be minimized.
2. On the Android Local build open **Computer → Scan QR code**. If a workspace is already open use its connection controls to add a computer.
3. Scan the code in the Kivio Direct window. Compare both groups of four characters, then tap **Connect to computer**. Refresh expired codes on Windows.
4. If a VPN or virtual adapter is selected, switch the network in the pairing window. Choose the interface on the same subnet as your phone. Discovery can fail on guest Wi-Fi or networks that isolate clients.

Once a previously paired phone reconnects the first QR is retired. Choose **连接另一台手机** to display a fresh code deliberately. The window title distinguishes an active phone, a phone between sessions and a failed connection to the local desktop. If the desktop has restarted and the phone cannot reconnect, open Kivio desktop and click **重新连接**. The helper does not launch the desktop in the background.

The direct code is separate from the desktop browser-access code. No reverse proxy, public hostname, shared password or installed certificate is required. Closing the direct window stops this listener and its event streams. It does not revoke an existing desktop grant. Remove a device using the desktop's authorized device controls when retiring a phone.

## Boundaries

* The helper queries the local desktop CLI using `status --json` and `pair --url … --json`. It needs the current host to report a matching runtime, descriptor, environment ID and version 1 protocol. It does not edit desktop settings, install a service, enable startup or create firewall exceptions.
* A single private IPv4 interface is chosen. The first available TCP port between 4946 and 4951 is used. Requests from outside its subnet are rejected. Discovery advertises a label and public metadata over mDNS. No QR grant is broadcast.
* Each desktop environment has a private key under the current user's LocalAppData Kivio Direct directory, protected by Windows DPAPI. The QR pins the full SPKI. The human-readable check code is a short prefix. Android ties the logical host name, TLS certificate, selected address and Kivio environment together. A change of IP still requires the same pinned identity.
* The QR is single-use and valid for at most five minutes. The desktop still authenticates requests with its regular proof-bound protocol. The bridge restricts requests to the native API, signed preview paths, token exchange and ticketed event stream. It does not serve the web app or forward arbitrary cookies, origin or local IPC credentials.
* The current listener supports IPv4 and Android Local. Other clients can continue using Kivio Link or their existing trusted routes.

## Build and test

From this directory in a Windows x64 MSVC development environment with Rust and the Windows SDK, run `cargo test --locked`, `cargo clippy --all-targets --locked -- -D warnings`, then `cargo build --release --locked`. The output is a standalone Win32 application. Local development builds are unsigned.

The ignored `avd::local_camera` integration test is for an isolated Kivio Host instance and an Android emulator. It uses a temporary key, the emulator's host address, and a loopback-only listener. The test requires `KIVIO_ANDROID_FIXTURE` pointing to a disposable `LAN-QA/data` directory and `KIVIO_TEST_BINARY` pointing to its host binary. Treat the generated camera matrix like an active pairing code. Never commit the fixture or use personal account data.

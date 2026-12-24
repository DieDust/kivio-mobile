#![cfg_attr(all(windows, not(test)), windows_subsystem = "windows")]
#[cfg(test)]
mod avd;
mod desktop;
mod gateway;
mod identity;
#[cfg(windows)]
mod session;
#[cfg(windows)]
mod windows;

fn main() {
    #[cfg(windows)]
    windows::run();
    #[cfg(not(windows))]
    eprintln!("Kivio Direct requires Windows.");
}

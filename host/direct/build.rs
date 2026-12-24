fn main() {
    #[cfg(windows)]
    {
        println!("cargo:rerun-if-changed=kivio.ico");
        winresource::WindowsResource::new()
            .set_icon("kivio.ico")
            .set("FileDescription", "Kivio 直连 · 局域网扫码配对预览版")
            .set("ProductName", "Kivio Direct")
            .set("OriginalFilename", "Kivio-Direct-x64.exe")
            .compile()
            .expect("compile Kivio icon");
    }
}

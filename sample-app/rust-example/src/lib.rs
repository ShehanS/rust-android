use std::ffi::c_void;
use std::process::Command;

use jni::{JNIEnv, objects::JClass, sys::jstring};

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_github_shehans_rustandroid_sample_MainActivity_runRust(
    _env: *mut c_void,
    _class: *mut c_void,
) -> i32 {
    run()
}

pub fn run() -> i32 {
    52
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_github_shehans_rustandroid_sample_MainActivity_deviceSpecs(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    match env.new_string(device_specs()) {
        Ok(specs) => specs.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

pub fn device_specs() -> String {
    let model = android_property("ro.product.model");
    let manufacturer = android_property("ro.product.manufacturer");
    let android = android_property("ro.build.version.release");
    let api = android_property("ro.build.version.sdk");
    let abis = android_property("ro.product.cpu.abilist");
    let architecture = std::env::consts::ARCH;
    let memory = total_memory_kib()
        .map(|kib| format!("{:.2} GiB", kib as f64 / (1024.0 * 1024.0)))
        .unwrap_or_else(|| "Unavailable".to_owned());

    format!(
        "Device: {manufacturer} {model}\nAndroid: {android} (API {api})\nCPU architecture: {architecture}\nSupported ABIs: {abis}\nTotal RAM: {memory}"
    )
}

fn android_property(name: &str) -> String {
    Command::new("/system/bin/getprop")
        .arg(name)
        .output()
        .ok()
        .filter(|output| output.status.success())
        .map(|output| String::from_utf8_lossy(&output.stdout).trim().to_owned())
        .filter(|value| !value.is_empty())
        .unwrap_or_else(|| "Unavailable".to_owned())
}

fn total_memory_kib() -> Option<u64> {
    let meminfo = std::fs::read_to_string("/proc/meminfo").ok()?;
    let total = meminfo
        .lines()
        .find_map(|line| line.strip_prefix("MemTotal:"))?;
    total.split_whitespace().next()?.parse().ok()
}

fn main() {
    let lame_dir = "vendor/libmp3lame";
    let sources = [
        "bitstream.c",
        "encoder.c",
        "fft.c",
        "gain_analysis.c",
        "id3tag.c",
        "lame.c",
        "newmdct.c",
        "presets.c",
        "psymodel.c",
        "quantize.c",
        "quantize_pvt.c",
        "reservoir.c",
        "set_get.c",
        "tables.c",
        "takehiro.c",
        "util.c",
        "vbrquantize.c",
        "VbrTag.c",
        "version.c",
    ];

    let mut build = cc::Build::new();
    build
        .include(lame_dir)
        .include(format!("{lame_dir}/include"))
        .include(format!("{lame_dir}/libmp3lame"))
        .define("HAVE_CONFIG_H", None)
        .define("NDEBUG", None)
        .flag_if_supported("-ffunction-sections")
        .flag_if_supported("-fdata-sections")
        .warnings(false);

    let target_os = std::env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    if target_os == "android" {
        build.flag_if_supported("-Oz");
    } else {
        build.opt_level_str("s");
    }

    for src in &sources {
        let p = format!("{lame_dir}/libmp3lame/{src}");
        println!("cargo:rerun-if-changed={p}");
        build.file(p);
    }
    println!("cargo:rerun-if-changed={lame_dir}/config.h");
    println!("cargo:rerun-if-changed={lame_dir}/include/lame.h");

    build.compile("mp3lame");
    println!("cargo:rustc-link-lib=m");
}

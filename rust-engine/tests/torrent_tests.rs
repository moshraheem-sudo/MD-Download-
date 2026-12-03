use irq_engine::{
    compute_backoff_seconds, resolve_contained_path, sanitize_relative_path, SessionConfigDto,
};
use std::path::Path;

#[test]
fn rejects_path_traversal_variants() {
    assert!(sanitize_relative_path("../secret.txt").is_err());
    assert!(sanitize_relative_path("folder/../../etc/passwd").is_err());
    assert!(sanitize_relative_path("/etc/passwd").is_err());
    assert!(sanitize_relative_path("C:\\Windows\\system32").is_err());
    assert!(sanitize_relative_path("bad\0file.bin").is_err());
    assert!(sanitize_relative_path("").is_err());

    let valid = sanitize_relative_path("Ubuntu/iso/ubuntu-24.04.iso").unwrap();
    assert_eq!(valid.to_string_lossy().replace('\\', "/"), "Ubuntu/iso/ubuntu-24.04.iso");
}

#[test]
fn containment_check_accepts_child_under_temp_dir() {
    let temp = std::env::temp_dir();
    let joined = resolve_contained_path(Path::new(&temp), "irq_test/sample.mkv").unwrap();
    assert!(joined.ends_with("irq_test/sample.mkv"));
}

#[test]
fn exponential_backoff_progresses_and_caps_at_160s() {
    assert_eq!(compute_backoff_seconds(0), 10);
    assert_eq!(compute_backoff_seconds(1), 20);
    assert_eq!(compute_backoff_seconds(2), 40);
    assert_eq!(compute_backoff_seconds(3), 80);
    assert_eq!(compute_backoff_seconds(4), 160);
    assert_eq!(compute_backoff_seconds(9), 160);
}

#[test]
fn session_config_roundtrip_serialization() {
    let cfg = SessionConfigDto {
        persistence_dir: "/data/user/0/app/files/rust_session".into(),
        download_limit_kb: 0,
        upload_limit_kb: 512,
        max_connections: 250,
        max_active_downloads: 3,
        dht_enabled: true,
        pex_enabled: true,
        lsd_enabled: true,
        utp_enabled: true,
        tcp_enabled: true,
        ipv6_enabled: true,
        stop_seeding_on_complete: true,
        listen_port_start: 6881,
        listen_port_end: 6891,
    };
    let json = serde_json::to_string(&cfg).unwrap();
    let decoded: SessionConfigDto = serde_json::from_str(&json).unwrap();
    assert_eq!(decoded.upload_limit_kb, 512);
    assert!(decoded.dht_enabled);
}

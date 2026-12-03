use serde::{Deserialize, Serialize};
use std::path::{Component, Path, PathBuf};
use thiserror::Error;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TorrentState {
    Initializing,
    FetchingMetadata,
    FindingPeers,
    CheckingFiles,
    Queued,
    Downloading,
    Stalled,
    Paused,
    WaitingForNetwork,
    DiskError,
    Completed,
    Seeding,
    Failed,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum StallReason {
    None,
    NoNetwork,
    WaitingDhtBootstrap,
    TrackersUnreachable,
    ZeroSeedsAvailable,
    PeersChoked,
    DiskIoSlow,
    MetadataTimeout,
    VerificationRequired,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SessionConfigDto {
    pub persistence_dir: String,
    pub download_limit_kb: i32,
    pub upload_limit_kb: i32,
    pub max_connections: i32,
    pub max_active_downloads: i32,
    pub dht_enabled: bool,
    pub pex_enabled: bool,
    pub lsd_enabled: bool,
    pub utp_enabled: bool,
    pub tcp_enabled: bool,
    pub ipv6_enabled: bool,
    pub stop_seeding_on_complete: bool,
    pub listen_port_start: u16,
    pub listen_port_end: u16,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AddTorrentRequestDto {
    pub info_hash: String,
    pub name: String,
    pub magnet_uri: Option<String>,
    pub torrent_bytes_base64: Option<String>,
    pub save_directory_path: String,
    pub selected_file_indices: Vec<usize>,
    pub start_paused: bool,
    pub stop_seeding_on_complete: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TorrentFileDto {
    pub index: usize,
    pub path: String,
    pub name: String,
    pub size: u64,
    pub downloaded_bytes: u64,
    pub included: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MetadataPreviewDto {
    pub info_hash: String,
    pub name: String,
    pub total_size: u64,
    pub files: Vec<TorrentFileDto>,
    pub trackers: Vec<String>,
    pub magnet_uri: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TorrentSnapshotDto {
    pub info_hash: String,
    pub name: String,
    pub status: TorrentState,
    pub stall_reason: StallReason,
    pub progress: f32,
    pub total_size: u64,
    pub downloaded_bytes: u64,
    pub uploaded_bytes: u64,
    pub download_speed_bps: u64,
    pub upload_speed_bps: u64,
    pub eta_seconds: i64,
    pub seeds: i32,
    pub peers: i32,
    pub total_seeds: i32,
    pub total_peers: i32,
    pub completed_pieces: u32,
    pub total_pieces: u32,
    pub files: Vec<TorrentFileDto>,
    pub error_message: Option<String>,
    pub reconnect_attempts: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SessionHealthDto {
    pub is_running: bool,
    pub is_dht_running: bool,
    pub dht_nodes: u64,
    pub total_download_rate_bps: u64,
    pub total_upload_rate_bps: u64,
    pub listen_port: u16,
    pub listen_interfaces: String,
    pub ipv6_enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct JniEnvelope<T> {
    pub ok: bool,
    pub data: Option<T>,
    pub error: Option<String>,
}

impl<T> JniEnvelope<T> {
    pub fn success(data: T) -> Self {
        Self {
            ok: true,
            data: Some(data),
            error: None,
        }
    }

    pub fn failure(err: impl ToString) -> Self {
        Self {
            ok: false,
            data: None,
            error: Some(err.to_string()),
        }
    }
}

#[derive(Debug, Error)]
pub enum EngineError {
    #[error("Session is not initialized")]
    NotInitialized,
    #[error("Path traversal rejected: {0}")]
    UnsafePath(String),
    #[error("Invalid torrent input: {0}")]
    InvalidInput(String),
    #[error("Storage error: {0}")]
    Storage(String),
    #[error("Torrent error: {0}")]
    Torrent(String),
}

/// Validates and normalizes a torrent-relative path so that extracting or writing files
/// can never escape `base_dir` via `..`, leading `/`, Windows separators, null bytes, or drive prefixes.
pub fn sanitize_relative_path(raw: &str) -> Result<PathBuf, EngineError> {
    if raw.contains('\0') {
        return Err(EngineError::UnsafePath("null byte in path".into()));
    }
    let normalized = raw.replace('\\', "/");
    if normalized.starts_with('/') || (normalized.len() >= 2 && normalized.as_bytes()[1] == b':') {
        return Err(EngineError::UnsafePath(format!("absolute path not allowed: {raw}")));
    }

    let mut clean = PathBuf::new();
    for comp in Path::new(&normalized).components() {
        match comp {
            Component::Normal(seg) => {
                let s = seg.to_string_lossy();
                if s.is_empty() || s == "." || s == ".." {
                    return Err(EngineError::UnsafePath(format!("unsafe segment in path: {raw}")));
                }
                clean.push(seg);
            }
            Component::CurDir => {}
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => {
                return Err(EngineError::UnsafePath(format!("path escape rejected: {raw}")));
            }
        }
    }
    if clean.as_os_str().is_empty() {
        return Err(EngineError::UnsafePath("empty relative path".into()));
    }
    Ok(clean)
}

/// Resolves `raw_rel` safely inside `base_dir`, rejecting symlink or canonical prefix escapes.
pub fn resolve_contained_path(base_dir: &Path, raw_rel: &str) -> Result<PathBuf, EngineError> {
    let rel = sanitize_relative_path(raw_rel)?;
    let joined = base_dir.join(&rel);
    if base_dir.exists() {
        let canonical_base = base_dir
            .canonicalize()
            .map_err(|e| EngineError::Storage(e.to_string()))?;
        if joined.exists() {
            let canonical_target = joined
                .canonicalize()
                .map_err(|e| EngineError::Storage(e.to_string()))?;
            if !canonical_target.starts_with(&canonical_base) {
                return Err(EngineError::UnsafePath(format!(
                    "canonical path escapes base dir: {raw_rel}"
                )));
            }
        }
    }
    Ok(joined)
}

/// Exponential backoff delay for peer/tracker discovery stalls:
/// 10s -> 20s -> 40s -> 80s -> 160s (capped at 160s).
pub fn compute_backoff_seconds(attempt: u32) -> u64 {
    let shift = attempt.min(4);
    10u64.saturating_mul(1u64 << shift).min(160)
}

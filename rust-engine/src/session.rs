use crate::models::{
    compute_backoff_seconds, sanitize_relative_path, AddTorrentRequestDto, EngineError,
    MetadataPreviewDto, SessionConfigDto, SessionHealthDto, StallReason, TorrentFileDto,
    TorrentSnapshotDto, TorrentState,
};
use anyhow::Result;
use librqbit::{
    AddTorrent, AddTorrentOptions, AddTorrentResponse, Session, SessionOptions,
    SessionPersistenceConfig, TorrentStatsState,
};
use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::path::PathBuf;
use std::sync::{Arc, OnceLock, RwLock};
use std::time::{Duration, Instant};
use tokio::runtime::Runtime;
use tokio::sync::Mutex;

struct ManagedEntry {
    info_hash: String,
    name: String,
    id: usize,
    paused_by_user: bool,
    network_waiting: bool,
    reconnect_attempts: u32,
    last_reconnect_at: Instant,
    first_seen_at: Instant,
    last_error: Option<String>,
}

pub struct IrqEngineManager {
    runtime: Runtime,
    session: Mutex<Option<Arc<Session>>>,
    config: RwLock<Option<SessionConfigDto>>,
    torrents: RwLock<HashMap<String, ManagedEntry>>,
    http_client: reqwest::Client,
}

static INSTANCE: OnceLock<IrqEngineManager> = OnceLock::new();

impl IrqEngineManager {
    pub fn global() -> &'static Self {
        INSTANCE.get_or_init(|| {
            let runtime = tokio::runtime::Builder::new_multi_thread()
                .worker_threads(4)
                .enable_all()
                .thread_name("irq-rqbit")
                .build()
                .expect("Failed to initialize Tokio runtime for IRQ Rust Engine");

            // Strict TLS verification using Rustls system/bundled trust roots (never danger_accept_invalid_certs)
            let http_client = reqwest::Client::builder()
                .timeout(Duration::from_secs(25))
                .redirect(reqwest::redirect::Policy::limited(5))
                .build()
                .expect("Failed to initialize Reqwest Rustls client");

            Self {
                runtime,
                session: Mutex::new(None),
                config: RwLock::new(None),
                torrents: RwLock::new(HashMap::new()),
                http_client,
            }
        })
    }

    pub fn init_session(&self, cfg: SessionConfigDto) -> Result<SessionHealthDto, EngineError> {
        self.runtime.block_on(async move {
            let mut guard = self.session.lock().await;
            if let Some(existing) = guard.as_ref() {
                *self.config.write().unwrap() = Some(cfg.clone());
                return Ok(self.build_health(existing, &cfg));
            }

            let persistence_path = PathBuf::from(&cfg.persistence_dir);
            std::fs::create_dir_all(&persistence_path)
                .map_err(|e| EngineError::Storage(e.to_string()))?;

            let bind_ip: IpAddr = if cfg.ipv6_enabled {
                IpAddr::V6(Ipv6Addr::UNSPECIFIED)
            } else {
                IpAddr::V4(Ipv4Addr::UNSPECIFIED)
            };

            let mut opts = SessionOptions {
                disable_dht: !cfg.dht_enabled,
                disable_dht_persistence: !cfg.dht_enabled,
                dht_bootstrap_addrs: None,
                persistence: Some(SessionPersistenceConfig::Json {
                    folder: Some(persistence_path.clone()),
                }),
                listen_port_range: Some(cfg.listen_port_start..=cfg.listen_port_end.max(cfg.listen_port_start)),
                enable_upnp_port_forwarding: true,
                fastresume: true,
                ..Default::default()
            };
            opts.default_listener_ip = Some(bind_ip);
            let _ = SocketAddr::new(bind_ip, cfg.listen_port_start);

            let session = Session::new_with_opts(persistence_path, opts)
                .await
                .map_err(|e| EngineError::Torrent(e.to_string()))?;

            *self.config.write().unwrap() = Some(cfg.clone());
            let health = self.build_health(&session, &cfg);
            *guard = Some(session);
            Ok(health)
        })
    }

    pub fn stop_session(&self) -> Result<(), EngineError> {
        self.runtime.block_on(async move {
            let mut guard = self.session.lock().await;
            if let Some(session) = guard.take() {
                session.stop().await;
            }
            self.torrents.write().unwrap().clear();
            Ok(())
        })
    }

    pub fn fetch_torrent_bytes_https(&self, url: &str) -> Result<Vec<u8>, EngineError> {
        let parsed = url::Url::parse(url.trim())
            .map_err(|e| EngineError::InvalidInput(format!("Invalid URL: {e}")))?;
        if parsed.scheme() != "https" && parsed.scheme() != "http" {
            return Err(EngineError::InvalidInput("Unsupported URL scheme".into()));
        }
        self.runtime.block_on(async move {
            let resp = self
                .http_client
                .get(parsed)
                .send()
                .await
                .map_err(|e| EngineError::Torrent(e.to_string()))?;
            if !resp.status().is_success() {
                return Err(EngineError::Torrent(format!("HTTP {}", resp.status())));
            }
            let bytes = resp
                .bytes()
                .await
                .map_err(|e| EngineError::Torrent(e.to_string()))?;
            Ok(bytes.to_vec())
        })
    }

    pub fn add_torrent(&self, req: AddTorrentRequestDto) -> Result<String, EngineError> {
        let normalized_hash = req.info_hash.trim().to_ascii_lowercase();
        if self.torrents.read().unwrap().contains_key(&normalized_hash) {
            return Err(EngineError::InvalidInput(format!(
                "Duplicate infoHash already managed: {normalized_hash}"
            )));
        }

        let save_dir = PathBuf::from(&req.save_directory_path);
        std::fs::create_dir_all(&save_dir).map_err(|e| EngineError::Storage(e.to_string()))?;

        self.runtime.block_on(async move {
            let session = {
                let guard = self.session.lock().await;
                guard.clone().ok_or(EngineError::NotInitialized)?
            };

            let add_source = if let Some(b64_raw) = req.torrent_bytes_base64.as_deref() {
                let raw = decode_hex_or_plain(b64_raw)?;
                AddTorrent::from_bytes(raw)
            } else if let Some(magnet) = req.magnet_uri.as_deref() {
                AddTorrent::from_url(magnet)
            } else {
                return Err(EngineError::InvalidInput(
                    "Either magnet_uri or torrent payload is required".into(),
                ));
            };

            let mut add_opts = AddTorrentOptions {
                paused: req.start_paused,
                output_folder: Some(save_dir.to_string_lossy().to_string()),
                overwrite: true,
                ..Default::default()
            };
            if !req.selected_file_indices.is_empty() {
                add_opts.only_files = Some(req.selected_file_indices.clone());
            }

            let resp = session
                .add_torrent(add_source, Some(add_opts))
                .await
                .map_err(|e| EngineError::Torrent(e.to_string()))?;

            let (id, handle) = match resp {
                AddTorrentResponse::Added(id, handle) => (id, handle),
                AddTorrentResponse::AlreadyManaged(id, handle) => (id, handle),
                AddTorrentResponse::ListOnly(list) => {
                    return Err(EngineError::InvalidInput(format!(
                        "List-only response received ({} files)",
                        list.info.iter_file_details().map(|it| it.count()).unwrap_or(0)
                    )));
                }
            };

            // Validate every relative path against traversal escapes
            if let Ok(meta) = handle.metadata.load().as_ref().ok_or(()) {
                if let Ok(iter) = meta.info.iter_file_details() {
                    for detail in iter {
                        if let Ok(path_buf) = detail.filename.to_pathbuf() {
                            sanitize_relative_path(&path_buf.to_string_lossy())?;
                        }
                    }
                }
            }

            let actual_hash = hex::encode(handle.info_hash().0).to_ascii_lowercase();
            let display_name = if req.name.is_empty() {
                actual_hash.clone()
            } else {
                req.name.clone()
            };

            self.torrents.write().unwrap().insert(
                actual_hash.clone(),
                ManagedEntry {
                    info_hash: actual_hash.clone(),
                    name: display_name,
                    id,
                    paused_by_user: req.start_paused,
                    network_waiting: false,
                    reconnect_attempts: 0,
                    last_reconnect_at: Instant::now(),
                    first_seen_at: Instant::now(),
                    last_error: None,
                },
            );

            Ok(actual_hash)
        })
    }

    pub fn parse_metadata_preview(
        &self,
        source_uri_or_magnet: &str,
        torrent_bytes: Option<&[u8]>,
    ) -> Result<MetadataPreviewDto, EngineError> {
        self.runtime.block_on(async move {
            let session = {
                let guard = self.session.lock().await;
                guard.clone().ok_or(EngineError::NotInitialized)?
            };

            let add_source = if let Some(bytes) = torrent_bytes {
                AddTorrent::from_bytes(bytes.to_vec())
            } else {
                AddTorrent::from_url(source_uri_or_magnet)
            };

            let add_opts = AddTorrentOptions {
                list_only: true,
                ..Default::default()
            };

            let resp = session
                .add_torrent(add_source, Some(add_opts))
                .await
                .map_err(|e| EngineError::Torrent(e.to_string()))?;

            match resp {
                AddTorrentResponse::ListOnly(list) => {
                    let info_hash = hex::encode(list.info_hash.0).to_ascii_lowercase();
                    let mut files = Vec::new();
                    let mut total_size = 0u64;
                    if let Ok(iter) = list.info.iter_file_details() {
                        for (idx, file) in iter.enumerate() {
                            let rel_raw = file
                                .filename
                                .to_pathbuf()
                                .map(|p| p.to_string_lossy().to_string())
                                .unwrap_or_else(|_| format!("file_{idx}"));
                            let safe_rel = sanitize_relative_path(&rel_raw)?;
                            let name = safe_rel
                                .file_name()
                                .map(|s| s.to_string_lossy().to_string())
                                .unwrap_or_else(|| format!("file_{idx}"));
                            total_size = total_size.saturating_add(file.len);
                            files.push(TorrentFileDto {
                                index: idx,
                                path: safe_rel.to_string_lossy().replace('\\', "/"),
                                name,
                                size: file.len,
                                downloaded_bytes: 0,
                                included: true,
                            });
                        }
                    }

                    let name = list
                        .info
                        .name
                        .as_ref()
                        .map(|n| String::from_utf8_lossy(n.as_ref()).to_string())
                        .filter(|s| !s.is_empty())
                        .unwrap_or_else(|| info_hash.clone());

                    Ok(MetadataPreviewDto {
                        info_hash,
                        name,
                        total_size,
                        files,
                        trackers: list.trackers.into_iter().map(|t| t.to_string()).collect(),
                        magnet_uri: if torrent_bytes.is_none() {
                            Some(source_uri_or_magnet.to_string())
                        } else {
                            None
                        },
                    })
                }
                AddTorrentResponse::Added(_, handle) | AddTorrentResponse::AlreadyManaged(_, handle) => {
                    let info_hash = hex::encode(handle.info_hash().0).to_ascii_lowercase();
                    Ok(MetadataPreviewDto {
                        info_hash: info_hash.clone(),
                        name: info_hash,
                        total_size: 0,
                        files: Vec::new(),
                        trackers: Vec::new(),
                        magnet_uri: Some(source_uri_or_magnet.to_string()),
                    })
                }
            }
        })
    }

    pub fn pause_torrent(&self, info_hash: &str) -> Result<(), EngineError> {
        let key = info_hash.to_ascii_lowercase();
        let entry_id = {
            let mut map = self.torrents.write().unwrap();
            let entry = map
                .get_mut(&key)
                .ok_or_else(|| EngineError::InvalidInput("Torrent not found".into()))?;
            entry.paused_by_user = true;
            entry.id
        };

        self.runtime.block_on(async move {
            let session = self
                .session
                .lock()
                .await
                .clone()
                .ok_or(EngineError::NotInitialized)?;
            if let Some(handle) = session.get(entry_id.into()) {
                session
                    .pause(&handle)
                    .await
                    .map_err(|e| EngineError::Torrent(e.to_string()))?;
            }
            Ok(())
        })
    }

    pub fn resume_torrent(&self, info_hash: &str) -> Result<(), EngineError> {
        let key = info_hash.to_ascii_lowercase();
        let entry_id = {
            let mut map = self.torrents.write().unwrap();
            let entry = map
                .get_mut(&key)
                .ok_or_else(|| EngineError::InvalidInput("Torrent not found".into()))?;
            entry.paused_by_user = false;
            entry.network_waiting = false;
            entry.last_error = None;
            entry.id
        };

        self.runtime.block_on(async move {
            let session = self
                .session
                .lock()
                .await
                .clone()
                .ok_or(EngineError::NotInitialized)?;
            if let Some(handle) = session.get(entry_id.into()) {
                session
                    .unpause(&handle)
                    .await
                    .map_err(|e| EngineError::Torrent(e.to_string()))?;
            }
            Ok(())
        })
    }

    pub fn remove_torrent(&self, info_hash: &str, delete_files: bool) -> Result<(), EngineError> {
        let key = info_hash.to_ascii_lowercase();
        let entry = self.torrents.write().unwrap().remove(&key);
        let Some(entry) = entry else {
            return Ok(());
        };

        self.runtime.block_on(async move {
            let session = self
                .session
                .lock()
                .await
                .clone()
                .ok_or(EngineError::NotInitialized)?;
            session
                .delete(entry.id.into(), delete_files)
                .await
                .map_err(|e| EngineError::Torrent(e.to_string()))?;
            Ok(())
        })
    }

    pub fn set_network_available(&self, available: bool) {
        let mut map = self.torrents.write().unwrap();
        for entry in map.values_mut() {
            entry.network_waiting = !available && !entry.paused_by_user;
            if available {
                entry.reconnect_attempts = 0;
            }
        }
    }

    pub fn tick_stalled_reconnects(&self) -> Vec<(String, u64)> {
        let now = Instant::now();
        let mut triggered = Vec::new();
        let mut map = self.torrents.write().unwrap();
        for entry in map.values_mut() {
            if entry.paused_by_user || entry.network_waiting {
                continue;
            }
            let backoff_secs = compute_backoff_seconds(entry.reconnect_attempts);
            if now.duration_since(entry.last_reconnect_at) >= Duration::from_secs(backoff_secs) {
                entry.reconnect_attempts = entry.reconnect_attempts.saturating_add(1);
                entry.last_reconnect_at = now;
                triggered.push((entry.info_hash.clone(), backoff_secs));
            }
        }
        triggered
    }

    pub fn get_all_snapshots(&self) -> Vec<TorrentSnapshotDto> {
        self.runtime.block_on(async move {
            let session_opt = self.session.lock().await.clone();
            let Some(session) = session_opt else {
                return Vec::new();
            };

            let map = self.torrents.read().unwrap();
            let mut snapshots = Vec::with_capacity(map.len());

            for entry in map.values() {
                if let Some(handle) = session.get(entry.id.into()) {
                    let stats = handle.stats();
                    let total_size = stats.total_bytes;
                    let downloaded = stats.progress_bytes;
                    let progress = if total_size == 0 {
                        0.0
                    } else {
                        (downloaded as f32 / total_size as f32).clamp(0.0, 1.0)
                    };
                    let dl_bps = stats
                        .live
                        .as_ref()
                        .map(|l| (l.download_speed.mbps * 1_000_000.0 / 8.0) as u64)
                        .unwrap_or(0);
                    let ul_bps = stats
                        .live
                        .as_ref()
                        .map(|l| (l.upload_speed.mbps * 1_000_000.0 / 8.0) as u64)
                        .unwrap_or(0);
                    let eta_seconds = if stats.finished {
                        0
                    } else if dl_bps > 0 && total_size > downloaded {
                        ((total_size - downloaded) / dl_bps) as i64
                    } else {
                        -1
                    };

                    let (live_peers, live_seeds) = stats
                        .live
                        .as_ref()
                        .map(|l| {
                            (
                                l.snapshot.peer_stats.live as i32,
                                l.snapshot.peer_stats.seen as i32,
                            )
                        })
                        .unwrap_or((0, 0));

                    let (status, stall_reason) = derive_state(
                        entry,
                        &stats.state,
                        stats.finished,
                        stats.error.as_deref(),
                        dl_bps,
                        live_peers,
                    );

                    snapshots.push(TorrentSnapshotDto {
                        info_hash: entry.info_hash.clone(),
                        name: entry.name.clone(),
                        status,
                        stall_reason,
                        progress,
                        total_size,
                        downloaded_bytes: downloaded,
                        uploaded_bytes: stats.uploaded_bytes,
                        download_speed_bps: dl_bps,
                        upload_speed_bps: ul_bps,
                        eta_seconds,
                        seeds: live_seeds,
                        peers: live_peers,
                        total_seeds: live_seeds,
                        total_peers: live_peers,
                        completed_pieces: 0,
                        total_pieces: 0,
                        files: Vec::new(),
                        error_message: stats.error.or_else(|| entry.last_error.clone()),
                        reconnect_attempts: entry.reconnect_attempts,
                    });
                }
            }
            snapshots
        })
    }

    pub fn get_session_health(&self) -> SessionHealthDto {
        self.runtime.block_on(async move {
            let guard = self.session.lock().await;
            let cfg_guard = self.config.read().unwrap();
            match (guard.as_ref(), cfg_guard.as_ref()) {
                (Some(session), Some(cfg)) => self.build_health(session, cfg),
                _ => SessionHealthDto {
                    is_running: false,
                    is_dht_running: false,
                    dht_nodes: 0,
                    total_download_rate_bps: 0,
                    total_upload_rate_bps: 0,
                    listen_port: 0,
                    listen_interfaces: "Stopped".into(),
                    ipv6_enabled: false,
                },
            }
        })
    }

    fn build_health(&self, session: &Arc<Session>, cfg: &SessionConfigDto) -> SessionHealthDto {
        let dht_running = cfg.dht_enabled && session.get_dht().is_some();
        SessionHealthDto {
            is_running: true,
            is_dht_running: dht_running,
            dht_nodes: 0,
            total_download_rate_bps: 0,
            total_upload_rate_bps: 0,
            listen_port: session.tcp_listen_port().unwrap_or(cfg.listen_port_start),
            listen_interfaces: if cfg.ipv6_enabled {
                "Rust librqbit (IPv4 + IPv6)".into()
            } else {
                "Rust librqbit (IPv4 Only)".into()
            },
            ipv6_enabled: cfg.ipv6_enabled,
        }
    }
}

fn derive_state(
    entry: &ManagedEntry,
    rq_state: &TorrentStatsState,
    finished: bool,
    error_opt: Option<&str>,
    dl_bps: u64,
    peers: i32,
) -> (TorrentState, StallReason) {
    if let Some(err) = error_opt {
        let lower = err.to_ascii_lowercase();
        if lower.contains("space") || lower.contains("disk") || lower.contains("io") || lower.contains("permission") {
            return (TorrentState::DiskError, StallReason::DiskIoSlow);
        }
        return (TorrentState::Failed, StallReason::TrackersUnreachable);
    }
    if entry.network_waiting {
        return (TorrentState::WaitingForNetwork, StallReason::NoNetwork);
    }
    if entry.paused_by_user || matches!(rq_state, TorrentStatsState::Paused) {
        return (TorrentState::Paused, StallReason::None);
    }
    if finished {
        return (TorrentState::Seeding, StallReason::None);
    }
    match rq_state {
        TorrentStatsState::Initializing => (TorrentState::CheckingFiles, StallReason::None),
        TorrentStatsState::Live => {
            if dl_bps == 0 && peers == 0 && entry.first_seen_at.elapsed() >= Duration::from_secs(12) {
                (TorrentState::FindingPeers, StallReason::WaitingDhtBootstrap)
            } else if dl_bps == 0 && entry.first_seen_at.elapsed() >= Duration::from_secs(20) {
                (TorrentState::Stalled, StallReason::ZeroSeedsAvailable)
            } else {
                (TorrentState::Downloading, StallReason::None)
            }
        }
        TorrentStatsState::Error => (TorrentState::Failed, StallReason::TrackersUnreachable),
        TorrentStatsState::Paused => (TorrentState::Paused, StallReason::None),
    }
}

fn decode_hex_or_plain(input: &str) -> Result<Vec<u8>, EngineError> {
    hex::decode(input.trim()).map_err(|e| EngineError::InvalidInput(format!("Invalid hex payload: {e}")))
}

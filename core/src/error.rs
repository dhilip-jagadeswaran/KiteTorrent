#[derive(Debug, Clone, uniffi::Enum)]
pub enum ErrorKind {
    InvalidInput,
    StorageError,
    DiskFull,
    NetworkError,
    TrackerFailed,
    NoSeeders,
    NotFound,
    EngineStopped,
    AlreadyExists,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum KiteError {
    #[error("{detail}")]
    Engine { kind: ErrorKind, detail: String },
}

impl KiteError {
    pub fn new(kind: ErrorKind, message: impl Into<String>) -> Self {
        Self::Engine {
            kind,
            detail: message.into(),
        }
    }

    pub fn invalid_input(message: impl Into<String>) -> Self {
        Self::new(ErrorKind::InvalidInput, message)
    }

    pub fn storage(message: impl Into<String>) -> Self {
        Self::new(ErrorKind::StorageError, message)
    }

    pub fn not_found(id: &str) -> Self {
        Self::new(ErrorKind::NotFound, format!("Torrent not found: {id}"))
    }

    pub fn engine_stopped() -> Self {
        Self::new(ErrorKind::EngineStopped, "Engine is stopped")
    }
}

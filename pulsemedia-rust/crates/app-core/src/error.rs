use thiserror::Error;

#[derive(Debug, Error)]
pub enum AppError {
    #[error("Invalid media URL: {0}")]
    InvalidUrl(String),

    #[error("Security violation: {0}")]
    SecurityViolation(String),

    #[error("Network error: {0}")]
    Network(String),

    #[error("HTTP error {status}: {message}")]
    Http { status: u16, message: String },

    #[error("Database error: {0}")]
    Database(String),

    #[error("Storage error: {0}")]
    Storage(String),

    #[error("Duplicate download: {0}")]
    Duplicate(String),

    #[error("Wi-Fi only mode is enabled")]
    WifiRequired,

    #[error("Media processing error: {0}")]
    MediaProcessing(String),

    #[error("Operation cancelled")]
    Cancelled,

    #[error("Not found: {0}")]
    NotFound(String),

    #[error("Unsupported feature on this platform: {0}")]
    Unsupported(String),

    #[error("{0}")]
    Other(String),
}

pub type AppResult<T> = Result<T, AppError>;

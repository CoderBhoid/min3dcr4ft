use anyhow::{Result, bail};
use mine3d_brain::config::BrainConfig;
use mine3d_brain::daemon::run_daemon;
use std::path::PathBuf;
use tokio::signal::unix::{SignalKind, signal};
use tokio::sync::watch;

fn parse_config_path() -> Result<PathBuf> {
    let mut args = std::env::args().skip(1);
    let mut config_path = PathBuf::from("mine3d-brain.toml");
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--config" => {
                let Some(val) = args.next() else {
                    bail!("--config requires a file path");
                };
                config_path = PathBuf::from(val);
            }
            other => bail!("unexpected argument: {other}"),
        }
    }
    Ok(config_path)
}

#[tokio::main]
async fn main() -> Result<()> {
    let config_path = parse_config_path()?;
    let config = BrainConfig::load_from_path(&config_path)?;
    let (shutdown_tx, shutdown_rx) = watch::channel(false);

    let mut sigterm = signal(SignalKind::terminate())?;
    let mut sigint = signal(SignalKind::interrupt())?;
    tokio::spawn(async move {
        tokio::select! {
            _ = sigint.recv() => {}
            _ = sigterm.recv() => {}
        }
        let _ = shutdown_tx.send(true);
    });

    run_daemon(config, shutdown_rx).await
}

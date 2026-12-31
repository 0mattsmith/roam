//! Updates from the same GitHub release the phone's come from, checked the same
//! way: the newest release that is not a pre-release, and its published sha256.

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tauri::AppHandle;

use crate::auth::host;

const LATEST: &str = "https://api.github.com/repos/0mattsmith/roam/releases/latest";

#[derive(Deserialize)]
struct Release {
    tag_name: String,
    assets: Vec<Asset>,
}

#[derive(Deserialize)]
struct Asset {
    name: String,
    browser_download_url: String,
}

#[derive(Serialize)]
pub struct Update {
    version: String,
}

/// By number, never as text: "0.2.99" is before "0.2.100".
fn newer(theirs: &str, ours: &str) -> bool {
    let parts = |v: &str| -> Vec<u64> { v.trim_start_matches('v').split('.').map(|p| p.parse().unwrap_or(0)).collect() };
    parts(theirs) > parts(ours)
}

fn client() -> Result<reqwest::Client, String> {
    // GitHub turns away a request that does not say who is asking.
    reqwest::Client::builder().user_agent("Roam desktop").build().map_err(|e| e.to_string())
}

async fn latest(app: &AppHandle) -> Result<Option<(String, String, String)>, String> {
    let release: Release = client()?
        .get(host(LATEST))
        .send()
        .await
        .and_then(|r| r.error_for_status())
        .map_err(|e| e.to_string())?
        .json()
        .await
        .map_err(|e| e.to_string())?;
    if !newer(&release.tag_name, &app.package_info().version.to_string()) {
        return Ok(None);
    }
    // The phone's half is published first, so for a few minutes a release has
    // no installer. That is not an update yet.
    let find = |end: &str| release.assets.iter().find(|a| a.name.ends_with(end)).map(|a| a.browser_download_url.clone());
    Ok(match (find("-setup.exe"), find("-setup.exe.sha256")) {
        (Some(exe), Some(sum)) => Some((release.tag_name.trim_start_matches('v').into(), exe, sum)),
        _ => None,
    })
}

#[tauri::command]
pub async fn check_update(app: AppHandle) -> Result<Option<Update>, String> {
    Ok(latest(&app).await?.map(|(version, _, _)| Update { version }))
}

/// Downloads the installer, checks it, and hands over to it. The installer
/// closes Roam, replaces it and opens it again.
#[tauri::command]
pub async fn install_update(app: AppHandle) -> Result<(), String> {
    let Some((version, exe, sum)) = latest(&app).await? else { return Err("Roam is up to date.".into()) };
    let http = client()?;
    let fetch = |url: String| {
        let http = http.clone();
        async move {
            let res = http.get(url).send().await.and_then(|r| r.error_for_status()).map_err(|e| e.to_string())?;
            res.bytes().await.map_err(|e| e.to_string())
        }
    };
    let wanted = String::from_utf8_lossy(&fetch(sum).await?).split_whitespace().next().unwrap_or("").to_lowercase();
    let bytes = fetch(exe).await?;
    let got: String = Sha256::digest(&bytes).iter().map(|b| format!("{b:02x}")).collect();
    if got != wanted {
        return Err("The update did not arrive intact. Try again.".into());
    }
    let path = std::env::temp_dir().join(format!("roam-desktop-{version}-setup.exe"));
    tokio::fs::write(&path, &bytes).await.map_err(|e| e.to_string())?;
    // Tauri's own installer flags: only a progress bar, and start Roam after.
    std::process::Command::new(&path)
        .args(["/P", "/R", "/UPDATE"])
        .spawn()
        .map_err(|e| format!("Could not start the update: {e}"))?;
    app.exit(0);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::newer;

    #[test]
    fn versions_compare_as_numbers() {
        assert!(newer("v0.2.100", "0.2.99"));
        assert!(!newer("v0.2.99", "0.2.100"));
        assert!(!newer("v0.2.99", "0.2.99"));
        assert!(newer("v0.3.1", "0.2.999"));
    }
}

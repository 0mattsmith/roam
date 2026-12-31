//! Drive, for the page: `roamdrive://localhost/...`, answered with the sign-in
//! added. An `<audio>` and an `<img>` cannot send one themselves.
//!
//!   files?q=...               files.list, as it comes
//!   media/<id>                a whole small file
//!   picture/<id>              the same, kept on disk
//!   audio/<id>?size=&type=    a piece of a song

use std::sync::Mutex;

use reqwest::StatusCode;
use tauri::http::{Request, Response};
use tauri::{AppHandle, Manager, State};

use crate::auth::{host, Auth, Refused};

/// How much of a song one request gets. An answer here is whole before the
/// page sees any of it, so the first is small: it is what a song starts on.
const FIRST: u64 = 512 * 1024;
const PIECE: u64 = 2 * 1024 * 1024;

pub struct Drive {
    http: reqwest::Client,
    /// The start of the song after this one.
    warm: Mutex<Option<(String, Vec<u8>)>>,
}

impl Default for Drive {
    fn default() -> Self {
        Self { http: reqwest::Client::new(), warm: Mutex::new(None) }
    }
}

type Answer = Response<Vec<u8>>;

pub async fn answer(app: &AppHandle, request: Request<Vec<u8>>) -> Answer {
    let uri = request.uri();
    let path = uri.path().trim_start_matches('/').to_string();
    let query = uri.query().unwrap_or("").to_string();
    let (kind, id) = path.split_once('/').unwrap_or((&path, ""));
    // Into a URL and a file name, so nothing but what Drive ids are made of.
    if kind != "files" && (id.is_empty() || !id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')) {
        return failed(404, "No such thing");
    }
    let range = request.headers().get("range").and_then(|v| v.to_str().ok()).map(str::to_string);
    let result = match kind {
        "files" => get(app, &format!("?{query}"), None).await.map(|b| ok(b, "application/json")),
        "media" => get(app, &format!("/{id}?alt=media"), None).await.map(|b| ok(b, "application/octet-stream")),
        "picture" => picture(app, id).await,
        "audio" => audio(app, id, &query, range.as_deref()).await,
        _ => Ok(failed(404, "No such thing")),
    };
    result.unwrap_or_else(|e| e)
}

/// Drive's answer, or the answer to give the page instead of it.
async fn get(app: &AppHandle, what: &str, range: Option<(u64, u64)>) -> Result<Vec<u8>, Answer> {
    let auth = app.state::<Auth>();
    let http = app.state::<Drive>().http.clone();
    let mut turned_down: Option<String> = None;
    loop {
        let token = auth.token(turned_down.as_deref()).await.map_err(|why| match why {
            Refused::SignedOut => failed(401, "Signed out"),
            Refused::Unreachable(message) => failed(503, &message),
        })?;
        let mut ask = http.get(host("https://www.googleapis.com/drive/v3/files") + what).bearer_auth(&token);
        if let Some((from, to)) = range {
            ask = ask.header("Range", format!("bytes={from}-{to}"));
        }
        let offline = |_| failed(503, "Google Drive is not answering. Is this computer online?");
        let res = ask.send().await.map_err(offline)?;
        // Once more with a new token: the old one may have been ended early.
        if res.status() == StatusCode::UNAUTHORIZED && turned_down.is_none() {
            turned_down = Some(token);
            continue;
        }
        if !res.status().is_success() {
            let status = res.status().as_u16();
            let body: serde_json::Value = res.json().await.unwrap_or_default();
            let said = body["error"]["message"].as_str().unwrap_or("no reason given");
            return Err(match status {
                404 => failed(404, "It is not on Drive any more. Sync the phone to catch up."),
                _ => failed(status, &format!("Google Drive said: {said}")),
            });
        }
        return res.bytes().await.map(|b| b.to_vec()).map_err(offline);
    }
}

/// Kept for good. Roam names a picture by the hash of what is in it, so the
/// file behind an id never changes.
async fn picture(app: &AppHandle, id: &str) -> Result<Answer, Answer> {
    let kept = app.path().app_cache_dir().ok().map(|dir| dir.join("pictures").join(id));
    if let Some(path) = &kept {
        if let Ok(bytes) = tokio::fs::read(path).await {
            return Ok(image(bytes));
        }
    }
    let bytes = get(app, &format!("/{id}?alt=media"), None).await?;
    if let Some(path) = &kept {
        let _ = tokio::fs::create_dir_all(path.parent().unwrap_or(path)).await;
        // Whole or not at all: half a picture would be kept for good too.
        let part = path.with_extension("part");
        if tokio::fs::write(&part, &bytes).await.is_ok() {
            let _ = tokio::fs::rename(&part, path).await;
        }
    }
    Ok(image(bytes))
}

fn image(bytes: Vec<u8>) -> Answer {
    let kind = if bytes.starts_with(b"\x89PNG") { "image/png" } else { "image/jpeg" };
    ok(bytes, kind)
}

async fn audio(app: &AppHandle, id: &str, query: &str, range: Option<&str>) -> Result<Answer, Answer> {
    let get_param = |key: &str| {
        url::form_urlencoded::parse(query.as_bytes()).find(|(k, _)| k == key).map(|(_, v)| v.into_owned())
    };
    let size: u64 = get_param("size").and_then(|s| s.parse().ok()).unwrap_or(0);
    let kind = get_param("type").filter(|t| t.starts_with("audio/")).unwrap_or_else(|| "audio/mpeg".into());
    let Some((from, to)) = piece(range, size) else { return Ok(failed(416, "Nothing there to play")) };

    let warm = app.state::<Drive>().warm.lock().ok().and_then(|w| match w.as_ref() {
        Some((song, start)) if song == id && from == 0 => Some(start.clone()),
        _ => None,
    });
    let bytes = match warm {
        Some(start) => start,
        None => get(app, &format!("/{id}?alt=media"), Some((from, to))).await?,
    };
    // By what came, not by what was asked for. A short answer is allowed, and
    // the player asks for the rest.
    let last = from + (bytes.len() as u64).max(1) - 1;
    Response::builder()
        .status(206)
        .header("Content-Type", kind)
        .header("Accept-Ranges", "bytes")
        .header("Content-Range", format!("bytes {from}-{last}/{size}"))
        .header("Access-Control-Allow-Origin", "*")
        .body(bytes)
        .map_err(|_| failed(500, "Could not answer"))
}

/// The bytes one request gets, first and last. None when there are none.
fn piece(range: Option<&str>, size: u64) -> Option<(u64, u64)> {
    let (from, to) = range.and_then(|r| r.trim().strip_prefix("bytes=")).unwrap_or("0-").split_once('-')?;
    let (from, to) = match (from.parse::<u64>(), to.parse::<u64>()) {
        (Ok(from), to) => (from, to.unwrap_or(u64::MAX)),
        // "bytes=-500": the last 500, how a player looks for an index.
        (Err(_), Ok(tail)) => (size.saturating_sub(tail), u64::MAX),
        _ => return None,
    };
    let most = if from == 0 { FIRST } else { PIECE };
    let last = to.min(size.checked_sub(1)?).min(from.saturating_add(most - 1));
    (from <= last).then_some((from, last))
}

/// Fetches the start of the next song, so it is here before it is wanted.
#[tauri::command]
pub async fn warm(app: AppHandle, drive: State<'_, Drive>, id: String, size: u64) -> Result<(), String> {
    let Some((from, to)) = piece(None, size) else { return Ok(()) };
    let path = format!("/{id}?alt=media");
    if !id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_') {
        return Ok(());
    }
    // Only a head start: if it fails, the song asks for itself.
    if let Ok(bytes) = get(&app, &path, Some((from, to))).await {
        if let Ok(mut warm) = drive.warm.lock() {
            *warm = Some((id, bytes));
        }
    }
    Ok(())
}

fn ok(bytes: Vec<u8>, kind: &str) -> Answer {
    Response::builder()
        .header("Content-Type", kind)
        .header("Access-Control-Allow-Origin", "*")
        .body(bytes)
        .unwrap_or_default()
}

fn failed(status: u16, message: &str) -> Answer {
    Response::builder()
        .status(status)
        .header("Content-Type", "application/json")
        .header("Access-Control-Allow-Origin", "*")
        .body(serde_json::json!({ "error": message }).to_string().into_bytes())
        .unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_request_gets_a_piece_and_never_more() {
        let size = 10 * 1024 * 1024;
        assert_eq!(piece(None, size), Some((0, FIRST - 1)));
        assert_eq!(piece(Some("bytes=0-"), size), Some((0, FIRST - 1)));
        assert_eq!(piece(Some("bytes=524288-"), size), Some((524288, 524288 + PIECE - 1)));
        assert_eq!(piece(Some("bytes=5-9"), size), Some((5, 9)));
        assert_eq!(piece(Some("bytes=-500"), size), Some((size - 500, size - 1)));
        assert_eq!(piece(Some("bytes=0-"), 100), Some((0, 99)));
    }

    #[test]
    fn past_the_end_is_nothing() {
        assert_eq!(piece(Some("bytes=100-"), 100), None);
        assert_eq!(piece(None, 0), None);
        assert_eq!(piece(Some("bytes=9-5"), 100), None);
        assert_eq!(piece(Some("bytes=-"), 100), None);
    }
}

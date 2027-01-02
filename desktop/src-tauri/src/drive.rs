//! Drive, for the page: `roamdrive://localhost/...`, answered with the sign-in
//! added. An `<audio>` and an `<img>` cannot send one themselves.
//!
//!   files?q=...               files.list, as it comes
//!   media/<id>                a whole small file
//!   meta/<id>                 its name and the folder it is in
//!   picture/<id>              the same, kept on disk
//!   audio/<id>?size=&type=    a piece of a song

use std::sync::Mutex;

use base64::{engine::general_purpose::STANDARD, Engine};
use reqwest::StatusCode;
use tauri::http::{Request, Response};
use tauri::{AppHandle, Manager, State};

use crate::auth::{host, Auth, Refused};

const FILES: &str = "https://www.googleapis.com/drive/v3/files";
const UPLOAD: &str = "https://www.googleapis.com/upload/drive/v3/files";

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
    if kind != "files" && !is_id(id) {
        return failed(404, "No such thing");
    }
    let range = request.headers().get("range").and_then(|v| v.to_str().ok()).map(str::to_string);
    let result = match kind {
        "files" => get(app, &format!("?{query}"), None).await.map(|b| ok(b, "application/json")),
        "media" => get(app, &format!("/{id}?alt=media"), None).await.map(|b| ok(b, "application/octet-stream")),
        "meta" => get(app, &format!("/{id}?fields=id,name,parents"), None).await.map(|b| ok(b, "application/json")),
        "picture" => picture(app, id).await,
        "audio" => audio(app, id, &query, range.as_deref()).await,
        _ => Ok(failed(404, "No such thing")),
    };
    result.unwrap_or_else(|e| e)
}

/// What went wrong, as a status and something to say.
type Trouble = (u16, String);

/// Drive's answer to a request, signed in. Built by a closure because it may
/// have to be sent twice.
async fn ask(
    app: &AppHandle,
    build: impl Fn(&reqwest::Client) -> reqwest::RequestBuilder,
) -> Result<Vec<u8>, Trouble> {
    let auth = app.state::<Auth>();
    let http = app.state::<Drive>().http.clone();
    let offline = |_| (503, "Google Drive is not answering. Is this computer online?".to_string());
    let mut turned_down: Option<String> = None;
    loop {
        let token = auth.token(turned_down.as_deref()).await.map_err(|why| match why {
            Refused::SignedOut => (401, "Signed out".to_string()),
            Refused::Unreachable(message) => (503, message),
        })?;
        let res = build(&http).bearer_auth(&token).send().await.map_err(offline)?;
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
                404 => (404, "It is not on Drive any more. Sync the phone to catch up.".into()),
                _ => (status, format!("Google Drive said: {said}")),
            });
        }
        return res.bytes().await.map(|b| b.to_vec()).map_err(offline);
    }
}

/// The same for a file or a listing, with the answer to give the page if not.
async fn get(app: &AppHandle, what: &str, range: Option<(u64, u64)>) -> Result<Vec<u8>, Answer> {
    ask(app, |http| {
        let request = http.get(host(FILES) + what);
        match range {
            Some((from, to)) => request.header("Range", format!("bytes={from}-{to}")),
            None => request,
        }
    })
    .await
    .map_err(|(status, message)| failed(status, &message))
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
    if !is_id(&id) {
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

/// They go into a URL and a file name, so nothing but what Drive makes them of.
fn is_id(id: &str) -> bool {
    !id.is_empty() && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
}

// ---- writing ---------------------------------------------------------------
//
// Writing, renaming, moving and making a folder, and none of them is delete. What a picture or a song
// holds cannot be replaced from here at all: a cover that is changed is renamed
// aside and a new file put beside it (invariant 6d in CLAUDE.md).

/// Writes one of Roam's own documents: over file `id`, or as a new file in
/// `parent`. Answers with the file's id.
#[tauri::command]
pub async fn save_json(
    app: AppHandle,
    id: Option<String>,
    parent: Option<String>,
    name: String,
    text: String,
) -> Result<String, String> {
    if !name.to_lowercase().ends_with(".json") {
        return Err("Only a .json file can be written over.".into());
    }
    match (id, parent) {
        (Some(id), _) if is_id(&id) => {
            let url = format!("{}/{id}?uploadType=media&fields=id", host(UPLOAD));
            ask(&app, |http| http.patch(&url).header("Content-Type", "application/json").body(text.clone()))
                .await
                .map(|_| id)
                .map_err(told)
        }
        (None, Some(parent)) => create(&app, &parent, &name, "application/json", text.into_bytes()).await,
        _ => Err("There is nowhere to write that.".into()),
    }
}

/// Puts a new picture in a folder, beside whatever is there.
#[tauri::command]
pub async fn add_picture(app: AppHandle, parent: String, name: String, data: String) -> Result<String, String> {
    let bytes = STANDARD.decode(data).map_err(|_| "That picture did not arrive whole.")?;
    let kind = if name.to_lowercase().ends_with(".png") { "image/png" } else { "image/jpeg" };
    create(&app, &parent, &name, kind, bytes).await
}

#[tauri::command]
pub async fn rename(app: AppHandle, id: String, name: String) -> Result<(), String> {
    if !is_id(&id) || name.trim().is_empty() {
        return Err("There is no such file.".into());
    }
    let url = format!("{}/{id}?fields=id", host(FILES));
    ask(&app, |http| http.patch(&url).json(&serde_json::json!({ "name": name }))).await.map(|_| ()).map_err(told)
}

/// Moves a file to another folder. It keeps its id, which is what the phone
/// knows a song by, so its heart and its plays go with it.
#[tauri::command]
pub async fn move_file(app: AppHandle, id: String, from: String, to: String, name: String) -> Result<(), String> {
    if ![&id, &from, &to].into_iter().all(|id| is_id(id)) || name.trim().is_empty() {
        return Err("There is no such file.".into());
    }
    let url = format!("{}/{id}?addParents={to}&removeParents={from}&fields=id", host(FILES));
    ask(&app, |http| http.patch(&url).json(&serde_json::json!({ "name": name }))).await.map(|_| ()).map_err(told)
}

/// Makes a folder in `parent`. Answers with its id.
#[tauri::command]
pub async fn make_folder(app: AppHandle, parent: String, name: String) -> Result<String, String> {
    if !is_id(&parent) || name.trim().is_empty() {
        return Err("There is no such folder.".into());
    }
    let about = serde_json::json!({ "name": name, "parents": [parent], "mimeType": "application/vnd.google-apps.folder" });
    let url = format!("{}?fields=id", host(FILES));
    made(&ask(&app, |http| http.post(&url).json(&about)).await.map_err(told)?)
}

fn made(answer: &[u8]) -> Result<String, String> {
    let made: serde_json::Value = serde_json::from_slice(answer).unwrap_or_default();
    made["id"].as_str().map(str::to_string).ok_or_else(|| "Google Drive did not say what it saved.".into())
}

async fn create(app: &AppHandle, parent: &str, name: &str, kind: &str, bytes: Vec<u8>) -> Result<String, String> {
    if !is_id(parent) {
        return Err("There is no such folder.".into());
    }
    let (edge, body) = upload(&serde_json::json!({ "name": name, "parents": [parent] }), kind, &bytes);
    let url = format!("{}?uploadType=multipart&fields=id", host(UPLOAD));
    let answer = ask(app, |http| {
        http.post(&url).header("Content-Type", format!("multipart/related; boundary={edge}")).body(body.clone())
    })
    .await
    .map_err(told)?;
    made(&answer)
}

/// A file and what it is called, in one request, as Drive wants them.
fn upload(about: &serde_json::Value, kind: &str, bytes: &[u8]) -> (String, Vec<u8>) {
    // Long and random enough not to turn up inside a picture.
    let edge = format!("roam{:032x}", rand::random::<u128>());
    let mut body = format!(
        "--{edge}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{about}\r\n--{edge}\r\nContent-Type: {kind}\r\n\r\n"
    )
    .into_bytes();
    body.extend_from_slice(bytes);
    body.extend_from_slice(format!("\r\n--{edge}--\r\n").as_bytes());
    (edge, body)
}

/// For the page, which knows this one word: the gate goes up on it.
fn told((status, message): Trouble) -> String {
    if status == 401 { "signed out".into() } else { message }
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
    fn an_upload_is_its_name_then_its_bytes() {
        let (edge, body) = upload(&serde_json::json!({ "name": "cover.jpg" }), "image/jpeg", b"\xff\xd8");
        let text = String::from_utf8_lossy(&body);
        assert!(text.starts_with(&format!("--{edge}\r\n")));
        assert!(text.contains("{\"name\":\"cover.jpg\"}"));
        assert!(body.ends_with(format!("\r\n--{edge}--\r\n").as_bytes()));
        assert!(body.windows(6).any(|w| w == b"\r\n\r\n\xff\xd8"));
    }

    #[test]
    fn past_the_end_is_nothing() {
        assert_eq!(piece(Some("bytes=100-"), 100), None);
        assert_eq!(piece(None, 0), None);
        assert_eq!(piece(Some("bytes=9-5"), 100), None);
        assert_eq!(piece(Some("bytes=-"), 100), None);
    }
}

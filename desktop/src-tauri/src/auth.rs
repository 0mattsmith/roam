//! Signing in to Google once, and staying signed in.
//!
//! The way Google asks a desktop app to: the person's own browser does the
//! signing in, and hands a code back to a socket on this computer (RFC 8252,
//! with PKCE). What it is traded for, a refresh token, goes in Windows' own
//! credential store and nowhere else. The page never sees it, or any token.

use std::time::{Duration, Instant};

use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tauri::{AppHandle, State};
use tauri_plugin_opener::OpenerExt;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::{Mutex, Notify};

// All of Drive, and not the narrower `drive.file`: that one is only for files
// this app made, and the music and its album.json files are the phone's.
const SCOPE: &str = "https://www.googleapis.com/auth/drive";
const SERVICE: &str = "Roam desktop";
const WAIT: Duration = Duration::from_secs(300);

/// Google's address, or a pretend one's in a test build.
pub fn host(real: &str) -> String {
    #[cfg(debug_assertions)]
    if let Ok(fake) = std::env::var("ROAM_FAKE_GOOGLE") {
        return real.replacen("https://", &format!("{fake}/"), 1);
    }
    real.to_string()
}

/// Why there is no token to be had.
#[derive(Debug, Clone, PartialEq)]
pub enum Refused {
    /// Nobody is signed in, or Google has ended it: ask for a sign-in.
    SignedOut,
    /// Google could not be reached, which says nothing about the sign-in.
    Unreachable(String),
}

#[derive(Clone, Default, Serialize, Deserialize)]
struct Kept {
    client_id: String,
    client_secret: String,
    refresh: Option<String>,
    /// What Google was asked for. A sign-in from before Roam could edit is for
    /// less, and cannot be widened without asking again.
    #[serde(default)]
    scope: String,
}

impl Kept {
    fn refresh(&self) -> Option<&String> {
        self.refresh.as_ref().filter(|_| self.scope == SCOPE)
    }
}

pub struct Auth {
    http: reqwest::Client,
    kept: Mutex<Option<Kept>>,
    /// Held while renewing, so ten covers asking at once renew once.
    access: Mutex<Option<(String, Instant)>>,
    /// Ends the sign-in being waited for, when another is started.
    again: Notify,
}

impl Auth {
    pub fn new() -> Self {
        let kept = entry()
            .and_then(|e| e.get_password().ok())
            .and_then(|text| serde_json::from_str(&text).ok());
        Self {
            http: reqwest::Client::new(),
            kept: Mutex::new(kept),
            access: Mutex::new(None),
            again: Notify::new(),
        }
    }

    async fn keep(&self, kept: Option<Kept>) -> Result<(), String> {
        let stored = match (&kept, entry()) {
            (_, None) => Err("Windows would not open its credential store".to_string()),
            (Some(k), Some(e)) => e
                .set_password(&serde_json::to_string(k).unwrap_or_default())
                .map_err(|e| format!("Windows would not keep the sign-in: {e}")),
            (None, Some(e)) => {
                let _ = e.delete_credential();
                Ok(())
            }
        };
        *self.kept.lock().await = kept;
        stored
    }

    /// A token that works now. `refused` is one Drive has just turned down.
    pub async fn token(&self, refused: Option<&str>) -> Result<String, Refused> {
        let mut access = self.access.lock().await;
        if let Some((token, until)) = access.as_ref() {
            if *until > Instant::now() && Some(token.as_str()) != refused {
                return Ok(token.clone());
            }
        }
        let kept = self.kept.lock().await.clone().unwrap_or_default();
        let Some(refresh) = kept.refresh().cloned() else { return Err(Refused::SignedOut) };
        let answer = self
            .trade(&[
                ("grant_type", "refresh_token"),
                ("refresh_token", &refresh),
                ("client_id", &kept.client_id),
                ("client_secret", &kept.client_secret),
            ])
            .await;
        match answer {
            Ok(tokens) => {
                *access = Some((tokens.access_token.clone(), tokens.until()));
                Ok(tokens.access_token)
            }
            Err(Trade::Said(code, _)) if code == "invalid_grant" => {
                *access = None;
                // The client stays, so signing in again is one press.
                let _ = self.keep(Some(Kept { refresh: None, ..kept })).await;
                Err(Refused::SignedOut)
            }
            Err(Trade::Said(code, about)) => Err(Refused::Unreachable(said(&code, &about))),
            Err(Trade::Unreachable) => {
                Err(Refused::Unreachable("Google is not answering. Is this computer online?".into()))
            }
        }
    }

    async fn trade(&self, form: &[(&str, &str)]) -> Result<Tokens, Trade> {
        let res = self
            .http
            .post(host("https://oauth2.googleapis.com/token"))
            .timeout(Duration::from_secs(20))
            .form(form)
            .send()
            .await
            .map_err(|_| Trade::Unreachable)?;
        if res.status().is_success() {
            return res.json().await.map_err(|_| Trade::Unreachable);
        }
        // A 5xx is Google having a bad moment, not an answer about the sign-in.
        if res.status().is_server_error() {
            return Err(Trade::Unreachable);
        }
        let body: Said = res.json().await.unwrap_or_default();
        Err(Trade::Said(body.error, body.error_description))
    }
}

enum Trade {
    Said(String, String),
    Unreachable,
}

#[derive(Default, Deserialize)]
#[serde(default)]
struct Said {
    error: String,
    error_description: String,
}

fn said(code: &str, about: &str) -> String {
    match code {
        "invalid_client" => "Google does not know that client ID and secret. Check both, and that the \
                             client is the Desktop app kind."
            .into(),
        _ => format!("Google said: {}", if about.is_empty() { code } else { about }),
    }
}

#[derive(Deserialize)]
struct Tokens {
    access_token: String,
    expires_in: u64,
    refresh_token: Option<String>,
    #[serde(default)]
    scope: String,
}

impl Tokens {
    /// A minute early, so one is never used as it runs out.
    fn until(&self) -> Instant {
        Instant::now() + Duration::from_secs(self.expires_in.saturating_sub(60))
    }
}

fn entry() -> Option<keyring::Entry> {
    keyring::Entry::new(SERVICE, "google").ok()
}

#[derive(Serialize)]
pub struct AuthState {
    has_client: bool,
    /// Signed in, but by a Roam that asked for less.
    asks_more: bool,
}

#[tauri::command]
pub async fn auth_state(auth: State<'_, Auth>) -> Result<AuthState, String> {
    let kept = auth.kept.lock().await;
    Ok(AuthState {
        has_client: kept.is_some(),
        asks_more: kept.as_ref().is_some_and(|k| k.refresh.is_some() && k.refresh().is_none()),
    })
}

#[tauri::command]
pub async fn forget_client(auth: State<'_, Auth>) -> Result<(), String> {
    *auth.access.lock().await = None;
    auth.keep(None).await
}

/// Opens the browser and waits for it to come back. The client is only needed
/// the first time.
#[tauri::command]
pub async fn sign_in(
    app: AppHandle,
    auth: State<'_, Auth>,
    client_id: Option<String>,
    client_secret: Option<String>,
) -> Result<(), String> {
    auth.again.notify_waiters();
    let kept = match (client_id, client_secret) {
        (Some(id), Some(secret)) => Kept {
            client_id: id.trim().into(),
            client_secret: secret.trim().into(),
            refresh: None,
            scope: String::new(),
        },
        _ => auth.kept.lock().await.clone().ok_or("The client ID and secret are needed first.")?,
    };

    let verifier = random();
    let state = random();
    let listener = TcpListener::bind("127.0.0.1:0").await.map_err(|e| e.to_string())?;
    let back = format!("http://127.0.0.1:{}", listener.local_addr().map_err(|e| e.to_string())?.port());
    let url = url::Url::parse_with_params(
        &host("https://accounts.google.com/o/oauth2/v2/auth"),
        &[
            ("client_id", kept.client_id.as_str()),
            ("redirect_uri", &back),
            ("response_type", "code"),
            ("scope", SCOPE),
            ("code_challenge", &challenge(&verifier)),
            ("code_challenge_method", "S256"),
            ("state", &state),
            // Both are needed for a refresh token on a second sign-in.
            ("access_type", "offline"),
            ("prompt", "consent"),
        ],
    )
    .map_err(|e| e.to_string())?;
    app.opener().open_url(url.as_str(), None::<&str>).map_err(|e| format!("Could not open the browser: {e}"))?;

    let code = tokio::select! {
        code = wait_for_code(&listener, &state) => code?,
        _ = tokio::time::sleep(WAIT) => return Err("Nothing came back from Google. Try again.".into()),
        _ = auth.again.notified() => return Err("superseded".into()),
    };
    let tokens = auth
        .trade(&[
            ("grant_type", "authorization_code"),
            ("code", &code),
            ("client_id", &kept.client_id),
            ("client_secret", &kept.client_secret),
            ("code_verifier", &verifier),
            ("redirect_uri", &back),
        ])
        .await
        .map_err(|e| match e {
            Trade::Said(code, about) => said(&code, &about),
            Trade::Unreachable => "Google is not answering. Is this computer online?".into(),
        })?;
    if !tokens.scope.split(' ').any(|s| s == SCOPE) {
        return Err("Roam was not allowed to use your Drive files. Try again, and tick that box.".into());
    }
    let refresh = tokens.refresh_token.clone().ok_or("Google did not give a lasting sign-in. Try again.")?;
    *auth.access.lock().await = Some((tokens.access_token.clone(), tokens.until()));
    auth.keep(Some(Kept { refresh: Some(refresh), scope: SCOPE.into(), ..kept })).await
}

/// The browser asks for a favicon too, and anything on this computer can knock:
/// only a request that carries our own `state` counts.
async fn wait_for_code(listener: &TcpListener, state: &str) -> Result<String, String> {
    loop {
        let (mut socket, _) = listener.accept().await.map_err(|e| e.to_string())?;
        let mut buffer = vec![0u8; 8192];
        let read = tokio::time::timeout(Duration::from_secs(5), socket.read(&mut buffer)).await;
        let Ok(Ok(n)) = read else { continue };
        let answer = code_in(&String::from_utf8_lossy(&buffer[..n]), state);
        let (status, words) = match &answer {
            Some(Ok(_)) => ("200 OK", "Roam is signed in. You can close this tab."),
            Some(Err(_)) => ("200 OK", "Roam was not signed in. You can close this tab and try again."),
            None => ("404 Not Found", "Nothing here."),
        };
        let page = format!(
            "<!DOCTYPE html><meta charset=utf-8><title>Roam</title><body style=\"margin:0;height:100vh;display:grid;\
             place-items:center;background:#070B0D;color:#E8EFF0;font:18px Segoe UI,sans-serif\">{words}"
        );
        let _ = socket
            .write_all(
                format!(
                    "HTTP/1.1 {status}\r\nContent-Type: text/html\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{page}",
                    page.len()
                )
                .as_bytes(),
            )
            .await;
        let _ = socket.shutdown().await;
        if let Some(answer) = answer {
            return answer;
        }
    }
}

/// None when the request is not Google coming back to THIS sign-in.
fn code_in(request: &str, state: &str) -> Option<Result<String, String>> {
    let path = request.lines().next()?.strip_prefix("GET ")?.split(' ').next()?;
    let url = url::Url::parse("http://127.0.0.1").ok()?.join(path).ok()?;
    let get = |key: &str| url.query_pairs().find(|(k, _)| k == key).map(|(_, v)| v.into_owned());
    if get("state")? != state {
        return None;
    }
    match (get("code"), get("error")) {
        (Some(code), _) => Some(Ok(code)),
        (None, Some(e)) if e == "access_denied" => Some(Err("The sign-in was cancelled.".into())),
        (None, e) => Some(Err(format!("Google said: {}", e.unwrap_or_default()))),
    }
}

fn random() -> String {
    let mut bytes = [0u8; 32];
    rand::rng().fill_bytes(&mut bytes);
    URL_SAFE_NO_PAD.encode(bytes)
}

fn challenge(verifier: &str) -> String {
    URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes()))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_code_counts_only_with_our_state() {
        let get = |path: &str| code_in(&format!("GET {path} HTTP/1.1\r\nHost: x\r\n\r\n"), "mine");
        assert_eq!(get("/?state=mine&code=4%2Fab"), Some(Ok("4/ab".into())));
        assert_eq!(get("/?state=theirs&code=4"), None);
        assert_eq!(get("/favicon.ico"), None);
        assert!(matches!(get("/?state=mine&error=access_denied"), Some(Err(_))));
        assert_eq!(code_in("", "mine"), None);
    }

    #[test]
    fn the_challenge_is_the_one_in_the_rfc() {
        assert_eq!(
            challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        );
    }
}

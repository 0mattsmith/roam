// No console window behind the app in a release build.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

//! Roam on a computer (docs/DESKTOP.md). The page is the web interface's; this
//! is what a page cannot do: keep a sign-in, read Drive with it, and update.

mod auth;
mod drive;
mod update;

use tauri::Manager;

fn main() {
    tauri::Builder::default()
        // First, or a second copy gets as far as opening a window.
        .plugin(tauri_plugin_single_instance::init(|app, _, _| {
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.unminimize();
                let _ = window.set_focus();
            }
        }))
        .plugin(tauri_plugin_window_state::Builder::default().build())
        .plugin(tauri_plugin_opener::init())
        .manage(auth::Auth::new())
        .manage(drive::Drive::default())
        .register_asynchronous_uri_scheme_protocol("roamdrive", |ctx, request, responder| {
            let app = ctx.app_handle().clone();
            tauri::async_runtime::spawn(async move {
                responder.respond(drive::answer(&app, request).await);
            });
        })
        .invoke_handler(tauri::generate_handler![
            auth::auth_state,
            auth::sign_in,
            auth::forget_client,
            drive::warm,
            drive::save_json,
            drive::add_picture,
            drive::rename,
            drive::move_file,
            drive::make_folder,
            update::check_update,
            update::install_update,
        ])
        .run(tauri::generate_context!())
        .expect("Roam could not start");
}

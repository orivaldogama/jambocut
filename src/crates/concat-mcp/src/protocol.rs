// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! The Model Context Protocol over a pair of streams: newline-delimited
//! JSON-RPC 2.0, one message a line, as the stdio transport has it.
//!
//! Both eras of the protocol are served, since clients of both are in
//! use. A *legacy* client (protocol 2025-11-25 and earlier) opens with
//! `initialize`, is answered with the version it asked for when this
//! server speaks it, and sends `notifications/initialized`. A *modern*
//! one (2026-07-28) sends no handshake: every request carries its
//! protocol version in `params._meta`, `server/discover` says what this
//! server is, and a version this server does not speak is refused with
//! `UnsupportedProtocolVersion` naming the ones it does. Nothing here is
//! kept per connection either way - the protocol version of a legacy
//! client is only remembered to answer `initialize` - so the two can mix.
//!
//! Tool calls run one at a time, in order, on the caller's thread; a
//! reader thread takes lines in meanwhile, so `ping`, `tools/list`,
//! `initialize` and `server/discover` - none of which needs the backend -
//! are answered and `notifications/cancelled` is heard while a long call
//! - `export_wait` - is in progress. A cancelled call sends nothing more,
//! as the protocol requires. A call already inside the backend cannot
//! always be interrupted (an edit applies or it does not); cancellation
//! stops it before it starts, stops `export_wait` between polls, and
//! suppresses its reply either way.

use std::collections::{HashMap, HashSet};
use std::io::{BufRead, Read, Write};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc;
use std::sync::{Arc, Mutex};

use serde_json::{Map, Value, json};

use crate::backend::Backend;
use crate::tools::{Context, Toolbox};

/// The newest protocol, served without a handshake.
pub const MODERN: &str = "2026-07-28";
/// The handshake-era protocols served, newest first.
pub const LEGACY: [&str; 4] = ["2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"];
/// The `_meta` keys a modern request carries.
const META_VERSION: &str = "io.modelcontextprotocol/protocolVersion";
const META_CAPABILITIES: &str = "io.modelcontextprotocol/clientCapabilities";
const META_SERVER: &str = "io.modelcontextprotocol/serverInfo";
/// The longest line read: a tool call's arguments are small.
const MAX_LINE: u64 = 16 * 1024 * 1024;
/// How many cancellations of requests not yet begun are remembered.
const EARLY_CANCELS: usize = 1024;

/// JSON-RPC's and MCP's error numbers.
mod code {
    pub const PARSE: i64 = -32700;
    pub const INVALID_REQUEST: i64 = -32600;
    pub const METHOD_NOT_FOUND: i64 = -32601;
    pub const INVALID_PARAMS: i64 = -32602;
    pub const INTERNAL: i64 = -32603;
    pub const UNSUPPORTED_VERSION: i64 = -32022;
}

/// What the agent is told about this server, once, when it connects.
const INSTRUCTIONS: &str = "Concat is a video editor; these tools edit its projects. A project is a folder: open one (project_open) or make one (project_create), then pass its folder as `path` to every other tool. Read timeline_read for the ids of lanes (tracks), clips and media. Times and durations are seconds on the timeline; positions within a clip (keyframes) are fractions from 0 to 1; sizes and offsets of titles and pictures are fractions of the frame. Every edit is one undoable step (edit_undo); edit_apply with a batch command makes several into one. Edits live in memory until project_save. To render, export_start then export_wait. preview_frame shows the frame at a time. A refused edit says why in the window's words and changes nothing.";

/// The server's name and version, as `serverInfo`.
fn server_info() -> Value {
    json!({
        "name": "concat",
        "title": "Concat",
        "version": env!("CARGO_PKG_VERSION"),
    })
}

/// The capabilities this server has: tools, and nothing else.
fn capabilities() -> Value {
    json!({ "tools": { "listChanged": false } })
}

/// Every version this server speaks, newest first.
fn supported() -> Vec<&'static str> {
    std::iter::once(MODERN).chain(LEGACY).collect()
}

/// The one writer of the output stream: a line and a flush, under a lock,
/// so a progress notification from a tool never lands inside a reply.
#[derive(Clone)]
struct Output(Arc<Mutex<Box<dyn Write + Send>>>);

impl Output {
    fn send(&self, message: &Value) {
        if let Ok(mut out) = self.0.lock() {
            // A line, never more: serde_json escapes the newlines a string
            // holds, and the compact form has none of its own.
            let _ = writeln!(out, "{message}");
            let _ = out.flush();
        }
    }
}

/// Which requests were cancelled: the ones running, by id and flag - a
/// transport may carry several at once, as Streamable HTTP POSTs do -
/// and ones not yet begun, by id.
#[derive(Default)]
struct Cancels {
    running: HashMap<String, Arc<AtomicBool>>,
    early: HashSet<String>,
}

/// The state one client session keeps between messages: which of its
/// requests were cancelled. A transport that carries each message on its
/// own (Streamable HTTP's POST) holds one of these for the session and
/// hands every message to it, so a `notifications/cancelled` POST reaches
/// the call another POST is still running. Cloning shares the state.
#[derive(Clone, Default)]
pub struct Session {
    cancels: Arc<Mutex<Cancels>>,
}

/// The tool catalogue, made once per process: generating its schemas on
/// every message made even `ping` pay for them. A panic while making it
/// is that message's internal error, not the process's end, and the next
/// message tries again.
fn toolbox() -> Option<Arc<Toolbox>> {
    static TOOLBOX: std::sync::OnceLock<Arc<Toolbox>> = std::sync::OnceLock::new();
    if let Some(toolbox) = TOOLBOX.get() {
        return Some(Arc::clone(toolbox));
    }
    let made = std::panic::catch_unwind(Toolbox::new).ok()?;
    Some(Arc::clone(TOOLBOX.get_or_init(|| Arc::new(made))))
}

/// A request handed from the reader to the worker.
struct Incoming {
    id: Value,
    method: String,
    params: Value,
}

/// Serves MCP on `input` and `output` until `input` ends, with `backend`
/// behind every tool. Returns once the last request has been answered and
/// the backend has finished.
pub fn serve(
    input: impl BufRead + Send + 'static,
    output: impl Write + Send + 'static,
    backend: Box<dyn Backend>,
) {
    Session::default().serve(input, output, backend);
}

impl Session {
    /// [`serve`], with this session's cancellation state: a cancellation
    /// that arrives on another transport of the same session - a second
    /// POST - is heard here too.
    pub fn serve(
        &self,
        input: impl BufRead + Send + 'static,
        output: impl Write + Send + 'static,
        mut backend: Box<dyn Backend>,
    ) {
        let output = Output(Arc::new(Mutex::new(Box::new(output))));
        let cancels = Arc::clone(&self.cancels);
        let (requests, queue) = mpsc::channel::<Incoming>();
        let reader = {
            let output = output.clone();
            let cancels = Arc::clone(&cancels);
            std::thread::Builder::new()
                .name("concat mcp read".to_owned())
                .spawn(move || read(input, &output, &cancels, &requests))
        };
        if reader.is_err() {
            eprintln!("concat mcp: could not start the reader");
            return;
        }
        let mut server = Server {
            output: output.clone(),
            cancels,
        };
        for incoming in queue {
            server.handle(incoming, backend.as_mut());
        }
        backend.finish();
    }
}

/// One message answered on its own, for a transport that carries a
/// request and its reply together (MCP Streamable HTTP's POST). The
/// reply as one JSON object, or `None` for a notification, which has
/// none. Progress notifications a tool raises on the way are dropped:
/// this transport answers once, at the end. A transport that can carry
/// them - Streamable HTTP's `text/event-stream` answer - wants
/// [`handle_one_streaming`] instead.
///
/// The message is one JSON object, however it is indented: a POST body
/// is not newline-delimited, so it is parsed whole and only then handed
/// to the line reader. A body that is not JSON is one parse error.
pub fn handle_one(message: &str, backend: Box<dyn Backend>) -> Option<String> {
    Session::default().handle_one(message, backend)
}

/// [`handle_one`], with every message the server writes handed to
/// `on_message` as it is written, one JSON object a call: a tool's
/// `notifications/progress` on the way (when the client sent a
/// `progressToken`), then the reply itself. The reply is also returned,
/// or `None` for a notification, which writes nothing.
pub fn handle_one_streaming(
    message: &str,
    backend: Box<dyn Backend>,
    on_message: impl Fn(&str) + Send + Sync + 'static,
) -> Option<String> {
    Session::default().handle_one_streaming(message, backend, on_message)
}

impl Session {
    /// [`handle_one`] on this session, so its cancellation state is
    /// shared with the session's other messages.
    pub fn handle_one(&self, message: &str, backend: Box<dyn Backend>) -> Option<String> {
        self.handle_one_streaming(message, backend, |_| {})
    }

    /// [`handle_one_streaming`] on this session.
    pub fn handle_one_streaming(
        &self,
        message: &str,
        backend: Box<dyn Backend>,
        on_message: impl Fn(&str) + Send + Sync + 'static,
    ) -> Option<String> {
        /// The output stream cut back into messages: `serve` writes one
        /// JSON object a line, so a line is a message.
        struct Sink<F> {
            on_message: F,
            pending: Vec<u8>,
            last: Arc<Mutex<Option<String>>>,
        }
        impl<F: Fn(&str)> Write for Sink<F> {
            fn write(&mut self, bytes: &[u8]) -> std::io::Result<usize> {
                self.pending.extend_from_slice(bytes);
                while let Some(at) = self.pending.iter().position(|&byte| byte == b'\n') {
                    let line: Vec<u8> = self.pending.drain(..=at).collect();
                    let Ok(text) = String::from_utf8(line) else {
                        continue;
                    };
                    let text = text.trim_end();
                    if text.is_empty() {
                        continue;
                    }
                    // The reply is the message carrying an id; a
                    // progress notification on the way is not it, and a
                    // cancelled call's last progress is not a reply.
                    if serde_json::from_str::<Value>(text)
                        .is_ok_and(|message| message.get("id").is_some())
                        && let Ok(mut last) = self.last.lock()
                    {
                        *last = Some(text.to_owned());
                    }
                    (self.on_message)(text);
                }
                Ok(bytes.len())
            }
            fn flush(&mut self) -> std::io::Result<()> {
                Ok(())
            }
        }
        let message = message
            .trim()
            .strip_prefix('\u{feff}')
            .unwrap_or(message.trim());
        if message.is_empty() {
            return None;
        }
        // One object, whole: pretty-printed or not. Anything else - not
        // JSON, or trailing matter after the object - is one parse
        // error, answered here rather than line by line.
        let compact = match serde_json::from_str::<Value>(message) {
            Ok(value) => value.to_string(),
            Err(error) => {
                let reply = failure(
                    Value::Null,
                    code::PARSE,
                    &format!("not JSON: {error}"),
                    None,
                )
                .to_string();
                on_message(&reply);
                return Some(reply);
            }
        };
        let last = Arc::new(Mutex::new(None));
        let input = std::io::Cursor::new(format!("{compact}\n").into_bytes());
        self.serve(
            std::io::BufReader::new(input),
            Sink {
                on_message,
                pending: Vec::new(),
                last: Arc::clone(&last),
            },
            backend,
        );
        last.lock().ok()?.clone()
    }
}

/// Reads lines until the input ends: answers what needs no backend at
/// once, and queues the rest.
fn read(
    input: impl BufRead,
    output: &Output,
    cancels: &Mutex<Cancels>,
    requests: &mpsc::Sender<Incoming>,
) {
    let mut input = input;
    let mut bytes = Vec::new();
    let mut first = true;
    loop {
        let read = next_line(&mut input, &mut bytes);
        let at_start = std::mem::take(&mut first);
        let line = match read {
            Line::End => return,
            Line::Text(text) => text,
            // JSON-RPC's own error for a message that cannot be read, and
            // the next line read as if nothing happened: one bad byte, or
            // one runaway line, is not the end of the session.
            Line::NotText => {
                output.send(&failure(
                    Value::Null,
                    code::PARSE,
                    "not JSON: the line is not UTF-8",
                    None,
                ));
                continue;
            }
            Line::TooLong => {
                output.send(&failure(
                    Value::Null,
                    code::PARSE,
                    &format!("not JSON: a line over {} MiB", MAX_LINE >> 20),
                    None,
                ));
                continue;
            }
        };
        // Some Windows shells start what they pipe with a byte-order mark,
        // which JSON allows a reader to pass over.
        let line = if at_start {
            line.strip_prefix('\u{feff}').unwrap_or(line)
        } else {
            line
        };
        if line.trim().is_empty() {
            continue;
        }
        let message = match serde_json::from_str::<Value>(line) {
            Ok(message) => message,
            Err(error) => {
                output.send(&failure(
                    Value::Null,
                    code::PARSE,
                    &format!("not JSON: {error}"),
                    None,
                ));
                continue;
            }
        };
        let Value::Object(mut message) = message else {
            // A batch, or a bare value: neither is a message since
            // 2025-06-18.
            output.send(&failure(
                Value::Null,
                code::INVALID_REQUEST,
                "a message is one JSON-RPC object; batches are not supported",
                None,
            ));
            continue;
        };
        let method = message
            .get("method")
            .and_then(Value::as_str)
            .map(str::to_owned);
        let id = message.remove("id");
        let params = message.remove("params").unwrap_or(Value::Null);
        match (method, id) {
            // A response from the client: this server sends no requests.
            (None, _) => {}
            (Some(method), None) => notification(&method, &params, cancels),
            (Some(_), Some(id)) if !(id.is_string() || id.is_i64() || id.is_u64()) => {
                output.send(&failure(
                    Value::Null,
                    code::INVALID_REQUEST,
                    "a request's id is a string or an integer",
                    None,
                ));
            }
            // What needs no backend is answered here, in the reader, so
            // it never waits behind a long tool call on the worker.
            (Some(method), Some(id)) if stateless(&method) => {
                output.send(&answer_stateless(&id, &method, &params));
            }
            (Some(method), Some(id)) => {
                if requests.send(Incoming { id, method, params }).is_err() {
                    return;
                }
            }
        }
    }
}

/// One line of input, as [`next_line`] reads it.
enum Line<'a> {
    /// Its text, with its newline when it had one.
    Text(&'a str),
    /// Bytes that are not UTF-8, which every JSON-RPC message is.
    NotText,
    /// Longer than [`MAX_LINE`]: read past to its end, and dropped.
    TooLong,
    /// The end of the input, or a read that failed.
    End,
}

/// Reads one line into `bytes`: up to and including the next newline, or
/// to the end of the input for a last line with none. A line over
/// [`MAX_LINE`] is kept no further than that: the rest of it is read past
/// and dropped, so no part of it is ever taken for a line of its own - a
/// tail that happened to be a request would otherwise be run.
fn next_line<'a>(input: &mut impl BufRead, bytes: &'a mut Vec<u8>) -> Line<'a> {
    bytes.clear();
    match Read::take(&mut *input, MAX_LINE + 1).read_until(b'\n', bytes) {
        Ok(0) | Err(_) => return Line::End,
        Ok(_) => {}
    }
    if bytes.last() != Some(&b'\n') && bytes.len() as u64 > MAX_LINE {
        skip_line(input);
        return Line::TooLong;
    }
    std::str::from_utf8(bytes).map_or(Line::NotText, Line::Text)
}

/// Reads past the rest of a line, its newline included, keeping none of
/// it.
fn skip_line(input: &mut impl BufRead) {
    loop {
        let (found, used) = match input.fill_buf() {
            Ok([]) => return,
            Ok(buffered) => match buffered.iter().position(|&byte| byte == b'\n') {
                Some(at) => (true, at + 1),
                None => (false, buffered.len()),
            },
            Err(error) if error.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => return,
        };
        input.consume(used);
        if found {
            return;
        }
    }
}

/// A notification: a cancellation is acted on; the rest need nothing.
fn notification(method: &str, params: &Value, cancels: &Mutex<Cancels>) {
    if method != "notifications/cancelled" {
        return;
    }
    let Some(id) = params.get("requestId") else {
        return;
    };
    let key = id.to_string();
    let Ok(mut cancels) = cancels.lock() else {
        return;
    };
    match cancels.running.get(&key) {
        Some(flag) => flag.store(true, Ordering::Relaxed),
        None => {
            if cancels.early.len() < EARLY_CANCELS {
                cancels.early.insert(key);
            }
        }
    }
}

/// A result, with the modern era's additions when the request was modern.
fn success(id: &Value, mut result: Value, params: &Value) -> Value {
    if modern_version(params).is_some()
        && let Some(object) = result.as_object_mut()
    {
        object.insert("resultType".to_owned(), json!("complete"));
        let meta = object
            .entry("_meta")
            .or_insert_with(|| Value::Object(Map::new()));
        if let Some(meta) = meta.as_object_mut() {
            meta.insert(META_SERVER.to_owned(), server_info());
        }
    }
    json!({ "jsonrpc": "2.0", "id": id, "result": result })
}

fn failure(id: Value, code: i64, message: &str, data: Option<Value>) -> Value {
    let mut error = json!({ "code": code, "message": message });
    if let Some(data) = data {
        error["data"] = data;
    }
    json!({ "jsonrpc": "2.0", "id": id, "error": error })
}

/// How long a client may keep a cacheable result, in milliseconds: none,
/// stale at once, so a client asks again whenever it wants it and nothing
/// is assumed about how long it holds on to the answer.
const TTL_MS: u64 = 0;
/// Who may keep it: anyone, any client or shared cache, while no such
/// result says anything of this user or machine - no path, no address, no
/// token. One that ever does makes it "private".
const CACHE_SCOPE: &str = "public";

/// Whether `method`'s result is one the protocol lets a client keep, and
/// so carries how long and for whom. Only the first two are served here;
/// the others are named so one served later carries the hints without
/// anybody having to remember them.
fn cacheable(method: &str) -> bool {
    matches!(
        method,
        "server/discover"
            | "tools/list"
            | "prompts/list"
            | "resources/list"
            | "resources/read"
            | "resources/templates/list"
    )
}

/// `reply` with the caching hints the 2026-07-28 protocol requires in a
/// cacheable method's complete result - a strict client turns the result
/// down without them. Anything else is passed on as it is: an error, or a
/// handshake-era result, whose versions define no hints.
fn with_cache_hints(method: &str, mut reply: Value) -> Value {
    if cacheable(method)
        && let Some(result) = reply.get_mut("result").and_then(Value::as_object_mut)
        && result.get("resultType").and_then(Value::as_str) == Some("complete")
    {
        result.insert("ttlMs".to_owned(), json!(TTL_MS));
        result.insert("cacheScope".to_owned(), json!(CACHE_SCOPE));
    }
    reply
}

/// The protocol version a request names in its `_meta`, if it names one.
fn modern_version(params: &Value) -> Option<&str> {
    params
        .get("_meta")
        .and_then(|meta| meta.get(META_VERSION))
        .and_then(Value::as_str)
}

struct Server {
    output: Output,
    cancels: Arc<Mutex<Cancels>>,
}

/// Whether `method` is answered without the backend, and so without
/// waiting behind a tool call: the handshake, discovery, the catalogue
/// and `ping`.
fn stateless(method: &str) -> bool {
    matches!(
        method,
        "ping" | "initialize" | "server/discover" | "tools/list"
    )
}

/// The reply to a [`stateless`] method, modern-era checks and caching
/// hints included; also the refusal a modern request of any method gets
/// for a version or metadata this server does not accept, which is
/// `Some` here and checked before a tool runs.
fn answer_stateless(id: &Value, method: &str, params: &Value) -> Value {
    if let Some(refusal) = modern_refusal(id, params) {
        return refusal;
    }
    let reply = match method {
        "ping" => success(id, json!({}), params),
        "initialize" => {
            let asked = params
                .get("protocolVersion")
                .and_then(Value::as_str)
                .unwrap_or_default();
            // The version asked for when it is one of the handshake
            // era's this server speaks; the newest of them otherwise,
            // which the client may then decline.
            let version = LEGACY
                .iter()
                .find(|known| **known == asked)
                .copied()
                .unwrap_or(LEGACY[0]);
            success(
                id,
                json!({
                    "protocolVersion": version,
                    "capabilities": capabilities(),
                    "serverInfo": server_info(),
                    "instructions": INSTRUCTIONS,
                }),
                params,
            )
        }
        "server/discover" => {
            let mut result = json!({
                "supportedVersions": supported(),
                "capabilities": capabilities(),
                "instructions": INSTRUCTIONS,
            });
            let mut meta = Map::new();
            meta.insert(META_SERVER.to_owned(), server_info());
            result["_meta"] = Value::Object(meta);
            let mut reply = success(id, result, params);
            reply["result"]["resultType"] = json!("complete");
            reply
        }
        "tools/list" => match toolbox() {
            // A panic making or listing the catalogue is this request's
            // internal error, not the reader thread's end.
            Some(toolbox) => {
                match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| toolbox.list())) {
                    Ok(tools) => success(id, json!({ "tools": tools }), params),
                    Err(_) => failure(
                        id.clone(),
                        code::INTERNAL,
                        "the tool catalogue failed inside the server",
                        None,
                    ),
                }
            }
            None => failure(
                id.clone(),
                code::INTERNAL,
                "the tool catalogue failed inside the server",
                None,
            ),
        },
        _ => failure(
            id.clone(),
            code::METHOD_NOT_FOUND,
            &format!("Method not found: {method}"),
            None,
        ),
    };
    with_cache_hints(method, reply)
}

/// Why a modern request is refused before anything else - its version,
/// then the metadata every modern request must carry - or `None`.
fn modern_refusal(id: &Value, params: &Value) -> Option<Value> {
    let version = modern_version(params)?;
    if !supported().contains(&version) {
        return Some(failure(
            id.clone(),
            code::UNSUPPORTED_VERSION,
            "Unsupported protocol version",
            Some(json!({ "supported": supported(), "requested": version })),
        ));
    }
    if version == MODERN
        && params
            .pointer(&format!("/_meta/{}", META_CAPABILITIES.replace('/', "~1")))
            .is_none()
    {
        return Some(failure(
            id.clone(),
            code::INVALID_PARAMS,
            &format!("a {MODERN} request carries {META_CAPABILITIES} in _meta"),
            None,
        ));
    }
    None
}

impl Server {
    fn handle(&mut self, incoming: Incoming, backend: &mut dyn Backend) {
        let Incoming { id, method, params } = incoming;
        let key = id.to_string();
        let flag = Arc::new(AtomicBool::new(false));
        if let Ok(mut cancels) = self.cancels.lock() {
            if cancels.early.remove(&key) {
                return;
            }
            cancels.running.insert(key.clone(), Arc::clone(&flag));
        }
        let reply = self.answer(&id, &method, &params, backend, &flag);
        if let Ok(mut cancels) = self.cancels.lock()
            && cancels
                .running
                .get(&key)
                .is_some_and(|held| Arc::ptr_eq(held, &flag))
        {
            cancels.running.remove(&key);
        }
        if !flag.load(Ordering::Relaxed) {
            self.output.send(&reply);
        }
    }

    fn answer(
        &mut self,
        id: &Value,
        method: &str,
        params: &Value,
        backend: &mut dyn Backend,
        cancelled: &AtomicBool,
    ) -> Value {
        if stateless(method) {
            return answer_stateless(id, method, params);
        }
        if let Some(refusal) = modern_refusal(id, params) {
            return refusal;
        }
        match method {
            "tools/call" => self.call(id, params, backend, cancelled),
            _ => failure(
                id.clone(),
                code::METHOD_NOT_FOUND,
                &format!("Method not found: {method}"),
                None,
            ),
        }
    }

    fn call(
        &mut self,
        id: &Value,
        params: &Value,
        backend: &mut dyn Backend,
        cancelled: &AtomicBool,
    ) -> Value {
        let Some(name) = params.get("name").and_then(Value::as_str) else {
            return failure(
                id.clone(),
                code::INVALID_PARAMS,
                "tools/call names a tool",
                None,
            );
        };
        let arguments = params.get("arguments").cloned().unwrap_or(Value::Null);
        if !(arguments.is_object() || arguments.is_null()) {
            return failure(
                id.clone(),
                code::INVALID_PARAMS,
                "a tool's arguments are an object",
                None,
            );
        }
        let token = params
            .pointer("/_meta/progressToken")
            .filter(|token| token.is_string() || token.is_i64() || token.is_u64())
            .cloned();
        let output = self.output.clone();
        let report = move |progress: f64, total: f64, message: String| {
            if let Some(token) = &token {
                output.send(&json!({
                    "jsonrpc": "2.0",
                    "method": "notifications/progress",
                    "params": {
                        "progressToken": token,
                        "progress": progress,
                        "total": total,
                        "message": message,
                    },
                }));
            }
        };
        // Cancelled while it waited its turn: the tool does not start,
        // so no edit is applied for a call the client already gave up
        // on. The reply is suppressed by `handle` either way.
        if cancelled.load(Ordering::Relaxed) {
            return failure(id.clone(), code::INTERNAL, "cancelled", None);
        }
        let Some(toolbox) = toolbox() else {
            return failure(
                id.clone(),
                code::INTERNAL,
                "the tool catalogue failed inside the server",
                None,
            );
        };
        let wants_progress = params.pointer("/_meta/progressToken").is_some();
        let context = Context {
            backend,
            cancelled,
            progress: wants_progress.then_some(&report as &dyn Fn(f64, f64, String)),
        };
        // A panic in a tool is that call's failure, not the server's end.
        let outcome = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            toolbox.call(name, arguments, context)
        }));
        match outcome {
            Ok(Some(outcome)) => {
                let mut result = json!({ "content": outcome.content, "isError": outcome.is_error });
                if let Some(structured) = outcome.structured {
                    result["structuredContent"] = structured;
                }
                success(id, result, params)
            }
            Ok(None) => failure(
                id.clone(),
                code::INVALID_PARAMS,
                &format!("Unknown tool: {name}"),
                None,
            ),
            Err(_) => failure(
                id.clone(),
                code::INTERNAL,
                &format!("the {name} tool failed inside the server"),
                None,
            ),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use concat_api::{ApiError, Request};

    /// A backend that answers every request with an empty object.
    struct Empty;

    impl Backend for Empty {
        fn call(&mut self, _: Request) -> Result<Value, ApiError> {
            Ok(json!({}))
        }

        fn describe(&self) -> Value {
            json!({ "mode": "test" })
        }
    }

    /// What the server wrote, kept for the test to read once it returns.
    #[derive(Clone, Default)]
    struct Written(Arc<Mutex<Vec<u8>>>);

    impl Write for Written {
        fn write(&mut self, bytes: &[u8]) -> std::io::Result<usize> {
            self.0.lock().expect("unpoisoned").extend_from_slice(bytes);
            Ok(bytes.len())
        }

        fn flush(&mut self) -> std::io::Result<()> {
            Ok(())
        }
    }

    /// Serves `input` to its end, and every line written back.
    fn served(input: Vec<u8>) -> Vec<Value> {
        let written = Written::default();
        serve(
            std::io::Cursor::new(input),
            written.clone(),
            Box::new(Empty),
        );
        let bytes = written.0.lock().expect("unpoisoned").clone();
        String::from_utf8(bytes)
            .expect("only text goes out")
            .lines()
            .map(|line| serde_json::from_str(line).expect("a JSON line"))
            .collect()
    }

    /// One request as a line.
    fn line(id: i64, method: &str, params: Value) -> Vec<u8> {
        let request = json!({ "jsonrpc": "2.0", "id": id, "method": method, "params": params });
        format!("{request}\n").into_bytes()
    }

    /// The `_meta` of a request from a client of `version`, with the
    /// capabilities a modern one must carry.
    fn meta(version: &str) -> Value {
        json!({ "_meta": {
            "io.modelcontextprotocol/protocolVersion": version,
            "io.modelcontextprotocol/clientCapabilities": {},
        } })
    }

    /// The reply carrying `id`.
    fn reply(lines: &[Value], id: i64) -> Value {
        lines
            .iter()
            .find(|line| line["id"] == id)
            .unwrap_or_else(|| panic!("no reply to {id}: {lines:?}"))
            .clone()
    }

    fn hinted(reply: &Value) -> bool {
        reply.pointer("/result/ttlMs").is_some() || reply.pointer("/result/cacheScope").is_some()
    }

    #[test]
    fn a_line_that_is_not_utf8_gets_one_parse_error_and_the_session_goes_on() {
        let mut input = b"\xff\xfe{\"id\": 3}\n".to_vec();
        input.extend(line(1, "ping", json!({})));
        let lines = served(input);
        assert_eq!(lines.len(), 2, "{lines:?}");
        assert_eq!(lines[0]["error"]["code"], -32700);
        assert_eq!(lines[0]["id"], Value::Null);
        assert_eq!(lines[1]["id"], 1);
        assert!(lines[1]["result"].is_object(), "{lines:?}");
    }

    #[test]
    fn a_bad_line_loses_none_of_the_requests_around_it() {
        let mut input = line(1, "ping", json!({}));
        input.extend(line(2, "tools/list", json!({})));
        input.extend(b"caf\xe9\n");
        input.extend(line(3, "tools/list", meta(MODERN)));
        let lines = served(input);
        assert_eq!(lines.len(), 4, "three answers and one error: {lines:?}");
        assert!(reply(&lines, 1)["result"].is_object());
        assert!(reply(&lines, 2)["result"]["tools"].is_array());
        assert!(reply(&lines, 3)["result"]["tools"].is_array());
        let refused: Vec<&Value> = lines.iter().filter(|line| line["id"].is_null()).collect();
        assert_eq!(refused.len(), 1);
        assert_eq!(refused[0]["error"]["code"], -32700);
    }

    #[test]
    fn a_last_request_without_a_newline_is_answered() {
        let mut input = line(9, "ping", json!({}));
        input.pop();
        let lines = served(input);
        assert_eq!(lines.len(), 1, "{lines:?}");
        assert_eq!(lines[0]["id"], 9);
    }

    #[test]
    fn a_line_over_the_cap_is_refused_once_and_none_of_it_runs() {
        // Blank up to the cap, so a reader that cut the line there would
        // pass over its head and run its tail.
        let mut input = vec![b' '; MAX_LINE as usize];
        input.extend(line(7, "ping", json!({})));
        input.extend(line(8, "ping", json!({})));
        let lines = served(input);
        assert_eq!(lines.len(), 2, "{lines:?}");
        assert_eq!(lines[0]["id"], Value::Null);
        assert_eq!(lines[0]["error"]["code"], -32700);
        assert_eq!(lines[1]["id"], 8);
        assert!(lines.iter().all(|line| line["id"] != 7), "the tail ran");
    }

    #[test]
    fn a_line_at_the_cap_is_read_whole() {
        let request = line(4, "ping", json!({}));
        let mut input = vec![b' '; MAX_LINE as usize + 1 - request.len()];
        input.extend(request);
        let lines = served(input);
        assert_eq!(lines.len(), 1, "{lines:?}");
        assert_eq!(lines[0]["id"], 4);
    }

    #[test]
    fn a_byte_order_mark_before_the_first_message_is_passed_over() {
        let mut input = "\u{feff}".as_bytes().to_vec();
        input.extend(line(1, "ping", json!({})));
        let lines = served(input);
        assert_eq!(lines.len(), 1, "{lines:?}");
        assert_eq!(lines[0]["id"], 1);
    }

    #[test]
    fn a_modern_discovery_and_tool_list_carry_the_caching_hints() {
        let mut input = line(1, "server/discover", meta(MODERN));
        input.extend(line(2, "tools/list", meta(MODERN)));
        let lines = served(input);
        let discovered = &reply(&lines, 1)["result"];
        assert_eq!(discovered["resultType"], "complete");
        assert_eq!(discovered["ttlMs"], 0);
        assert_eq!(discovered["cacheScope"], "public");
        assert!(discovered["supportedVersions"].is_array());
        assert_eq!(discovered["_meta"][META_SERVER]["name"], "concat");
        let listed = &reply(&lines, 2)["result"];
        assert_eq!(listed["resultType"], "complete");
        assert_eq!(listed["ttlMs"], 0);
        assert_eq!(listed["cacheScope"], "public");
        assert!(
            listed["tools"]
                .as_array()
                .is_some_and(|tools| !tools.is_empty())
        );
    }

    #[test]
    fn a_handshake_era_tool_list_carries_no_modern_fields() {
        let mut input = line(
            1,
            "initialize",
            json!({ "protocolVersion": LEGACY[0], "capabilities": {}, "clientInfo": { "name": "t", "version": "1" } }),
        );
        input.extend(line(2, "tools/list", json!({})));
        let lines = served(input);
        let listed = reply(&lines, 2);
        assert!(listed["result"]["tools"].is_array(), "{listed}");
        for field in ["resultType", "ttlMs", "cacheScope"] {
            assert!(listed["result"].get(field).is_none(), "{field}: {listed}");
        }
    }

    /// A backend whose export runs once, then is done.
    struct Exporting {
        polls: usize,
    }

    impl Backend for Exporting {
        fn call(&mut self, _: Request) -> Result<Value, ApiError> {
            self.polls += 1;
            let (state, fraction) = if self.polls == 1 {
                ("running", 0.5)
            } else {
                ("done", 1.0)
            };
            let value = json!({
                "job": "j1", "state": state, "stage": "rendering",
                "frame": 50, "total": 100, "fraction": fraction,
            });
            Ok(value)
        }

        fn describe(&self) -> Value {
            json!({ "mode": "test" })
        }
    }

    /// An `export_wait` call asking for progress, as a line.
    fn export_wait_call() -> String {
        let call = json!({
            "jsonrpc": "2.0", "id": 7, "method": "tools/call",
            "params": {
                "name": "export_wait",
                "arguments": { "job": "j1", "timeoutSeconds": 30 },
                "_meta": { "progressToken": "export-1" },
            },
        });
        call.to_string()
    }

    #[test]
    fn streaming_hands_progress_over_before_the_reply() {
        let heard: Arc<Mutex<Vec<Value>>> = Arc::default();
        let sink = Arc::clone(&heard);
        let reply = handle_one_streaming(
            &export_wait_call(),
            Box::new(Exporting { polls: 0 }),
            move |message| {
                let message = serde_json::from_str(message).expect("a JSON message");
                sink.lock().expect("unpoisoned").push(message);
            },
        );
        let reply = reply.expect("a reply");
        let heard = heard.lock().expect("unpoisoned");
        assert!(heard.len() >= 2, "{heard:?}");
        let (progress, last) = heard.split_at(heard.len() - 1);
        for message in progress {
            assert_eq!(message["method"], "notifications/progress");
            assert_eq!(message["params"]["progressToken"], "export-1");
        }
        assert_eq!(last[0]["id"], 7);
        assert_eq!(
            serde_json::from_str::<Value>(&reply).expect("JSON"),
            last[0]
        );
    }

    #[test]
    fn one_shot_answers_once_and_drops_the_progress() {
        let reply = handle_one(&export_wait_call(), Box::new(Exporting { polls: 0 }));
        let reply = reply.expect("a reply");
        let reply: Value = serde_json::from_str(&reply).expect("JSON");
        assert_eq!(reply["id"], 7);
        assert!(reply["result"].is_object(), "{reply}");
    }

    #[test]
    fn one_shot_takes_a_pretty_printed_object_whole() {
        // A Streamable HTTP POST body is one JSON object, however the
        // client chose to indent it; it is not newline-delimited.
        let pretty = serde_json::to_string_pretty(&json!({
            "jsonrpc": "2.0", "id": 3, "method": "ping", "params": {},
        }))
        .expect("JSON");
        assert!(pretty.contains('\n'));
        let reply = handle_one(&pretty, Box::new(Empty)).expect("a reply");
        let reply: Value = serde_json::from_str(&reply).expect("JSON");
        assert_eq!(reply["id"], 3);
        assert!(reply["result"].is_object(), "{reply}");
        // And a body that is not JSON at all is one parse error, not one
        // per line.
        let reply = handle_one("{\n  nope\n}", Box::new(Empty)).expect("a reply");
        let reply: Value = serde_json::from_str(&reply).expect("JSON");
        assert_eq!(reply["error"]["code"], -32700, "{reply}");
    }

    /// A backend that blocks in its first call until released.
    struct Blocking {
        release: mpsc::Receiver<()>,
        entered: mpsc::Sender<()>,
    }

    impl Backend for Blocking {
        fn call(&mut self, _: Request) -> Result<Value, ApiError> {
            let _ = self.entered.send(());
            let _ = self
                .release
                .recv_timeout(std::time::Duration::from_secs(30));
            Ok(json!({}))
        }

        fn describe(&self) -> Value {
            json!({ "mode": "test" })
        }
    }

    #[test]
    fn ping_and_tools_list_do_not_wait_behind_a_long_call() {
        let (release, released) = mpsc::channel::<()>();
        let (entered, inside) = mpsc::channel::<()>();
        let written = Written::default();
        let out = written.clone();
        let mut input = line(
            1,
            "tools/call",
            json!({ "name": "concat_version", "arguments": {} }),
        );
        input.extend(line(2, "ping", json!({})));
        input.extend(line(3, "tools/list", json!({})));
        let serving = std::thread::spawn(move || {
            serve(
                std::io::Cursor::new(input),
                out,
                Box::new(Blocking {
                    release: released,
                    entered,
                }),
            )
        });
        inside
            .recv_timeout(std::time::Duration::from_secs(30))
            .expect("the long call began");
        // Both answers arrive while the call is still blocked.
        let deadline = std::time::Instant::now() + std::time::Duration::from_secs(10);
        let ids = loop {
            let bytes = written.0.lock().expect("unpoisoned").clone();
            let ids: Vec<Value> = String::from_utf8(bytes)
                .expect("text")
                .lines()
                .filter_map(|line| serde_json::from_str::<Value>(line).ok())
                .map(|message| message["id"].clone())
                .collect();
            if ids.contains(&json!(2)) && ids.contains(&json!(3)) {
                break ids;
            }
            assert!(
                std::time::Instant::now() < deadline,
                "ping/tools/list waited behind the long call: {ids:?}"
            );
            std::thread::sleep(std::time::Duration::from_millis(10));
        };
        assert!(!ids.contains(&json!(1)), "the long call answered early");
        let _ = release.send(());
        serving.join().expect("the server ends");
    }

    #[test]
    fn a_cancellation_on_the_same_session_stops_a_running_one_shot() {
        // Streamable HTTP: the call and its cancellation are separate
        // POSTs, so the state between them is the session's, not one
        // message's.
        struct Running;
        impl Backend for Running {
            fn call(&mut self, _: Request) -> Result<Value, ApiError> {
                Ok(json!({
                    "job": "j1", "state": "running", "stage": "rendering",
                    "frame": 1, "total": 100, "fraction": 0.01,
                }))
            }
            fn describe(&self) -> Value {
                json!({ "mode": "test" })
            }
        }
        let session = Session::default();
        let waiting = session.clone();
        let (done, finished) = mpsc::channel();
        std::thread::spawn(move || {
            let reply = waiting.handle_one(&export_wait_call(), Box::new(Running));
            let _ = done.send(reply);
        });
        std::thread::sleep(std::time::Duration::from_millis(300));
        let cancel = json!({
            "jsonrpc": "2.0", "method": "notifications/cancelled",
            "params": { "requestId": 7 },
        });
        assert_eq!(
            session.handle_one(&cancel.to_string(), Box::new(Empty)),
            None
        );
        // A cancelled call sends nothing more: no reply at all.
        let reply = finished
            .recv_timeout(std::time::Duration::from_secs(10))
            .expect("the cancelled call ends");
        assert_eq!(reply, None);
    }

    #[test]
    fn errors_and_tool_results_carry_no_caching_hints() {
        let mut input = line(1, "tools/list", meta("1900-01-01"));
        input.extend(line(
            2,
            "tools/list",
            json!({ "_meta": { "io.modelcontextprotocol/protocolVersion": MODERN } }),
        ));
        input.extend(line(3, "server/discover", meta("1900-01-01")));
        let mut called = meta(MODERN);
        called["name"] = json!("concat_version");
        called["arguments"] = json!({});
        input.extend(line(4, "tools/call", called));
        let lines = served(input);
        assert_eq!(reply(&lines, 1)["error"]["code"], -32022);
        assert_eq!(reply(&lines, 2)["error"]["code"], -32602);
        assert_eq!(reply(&lines, 3)["error"]["code"], -32022);
        let result = reply(&lines, 4);
        assert_eq!(result["result"]["resultType"], "complete", "{result}");
        for id in 1..=4 {
            assert!(!hinted(&reply(&lines, id)), "{id}: {lines:?}");
        }
    }
}

use std::sync::{Arc, Mutex};
use std::sync::atomic::{AtomicBool, Ordering};
use jni::JNIEnv;
use jni::objects::{GlobalRef, JClass, JString, JValue};
use jni::sys::{jboolean, jfloat, jlong, JNI_TRUE, JNI_FALSE};
use jni::JavaVM;
use once_cell::sync::OnceCell;
use tokio::runtime::Runtime;
use tokio::sync::mpsc;
use futures::StreamExt;
use slog::{Discard, Logger, o};
use tsclientlib::{ConnectOptions, DisconnectOptions, Identity, StreamItem, ChannelId, MessageTarget};
use tsclientlib::audio::AudioHandler;
use tsclientlib::audio::opus::{Encoder, Application, Channels, SampleRate};
use tsproto_packets::packets::{AudioData, CodecType, InAudio, OutAudio};

static RUNTIME: OnceCell<Runtime> = OnceCell::new();
static ENGINE: OnceCell<Arc<Ts3Engine>> = OnceCell::new();

enum EngineCmd {
    Disconnect,
    SendAudio(Vec<i16>),
    JoinChannel(u64, String),
    SendText(String),
}

struct Ts3Engine {
    jvm: JavaVM,
    callback_obj: GlobalRef,
    is_connected: AtomicBool,
    is_talking: AtomicBool,
    tx_gain: Mutex<f32>,
    rx_boost: Mutex<f32>,
    cmd_tx: Mutex<Option<mpsc::UnboundedSender<EngineCmd>>>,
}

impl Ts3Engine {
    fn call_kotlin_void(&self, method: &str, sig: &str, args: &[JValue]) {
        if let Ok(mut env) = self.jvm.attach_current_thread() {
            let _ = env.call_method(&self.callback_obj, method, sig, args);
        }
    }

    fn call_kotlin_string(&self, method: &str, msg: &str) {
        if let Ok(mut env) = self.jvm.attach_current_thread() {
            if let Ok(jstr) = env.new_string(msg) {
                let _ = env.call_method(
                    &self.callback_obj,
                    method,
                    "(Ljava/lang/String;)V",
                    &[JValue::Object(&jstr)],
                );
            }
        }
    }

    fn call_kotlin_audio(&self, samples: &[i16]) {
        if let Ok(mut env) = self.jvm.attach_current_thread() {
            if let Ok(jarr) = env.new_short_array(samples.len() as i32) {
                if env.set_short_array_region(&jarr, 0, samples).is_ok() {
                    let _ = env.call_method(
                        &self.callback_obj,
                        "onAudioSamplesReceived",
                        "([S)V",
                        &[JValue::Object(&jarr)],
                    );
                }
            }
        }
    }
}

fn get_runtime() -> &'static Runtime {
    RUNTIME.get_or_init(|| Runtime::new().expect("Failed to create Tokio runtime"))
}

#[no_mangle]
pub extern "system" fn Java_com_example_ts3poc_Ts3NativeBridge_nativeInit(
    env: JNIEnv,
    _class: JClass,
    callback: jni::objects::JObject,
) {
    if ENGINE.get().is_none() {
        if let (Ok(jvm), Ok(global_ref)) = (env.get_java_vm(), env.new_global_ref(callback)) {
            let engine = Arc::new(Ts3Engine {
                jvm,
                callback_obj: global_ref,
                is_connected: AtomicBool::new(false),
                is_talking: AtomicBool::new(false),
                tx_gain: Mutex::new(1.0),
                rx_boost: Mutex::new(1.0),
                cmd_tx: Mutex::new(None),
            });
            let _ = ENGINE.set(engine);
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_ts3poc_Ts3NativeBridge_nativeConnect(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jlong,
    nickname: JString,
    server_pass: JString,
    default_channel: JString,
) -> jboolean {
    let engine = match ENGINE.get() {
        Some(e) => e.clone(),
        None => return JNI_FALSE,
    };

    let host_str: String = env.get_string(&host).map(|s| s.into()).unwrap_or_default();
    let nick_str: String = env.get_string(&nickname).map(|s| s.into()).unwrap_or_else(|_| "PoC_User".into());
    let pass_str: String = env.get_string(&server_pass).map(|s| s.into()).unwrap_or_default();
    let chan_str: String = env.get_string(&default_channel).map(|s| s.into()).unwrap_or_default();

    let (cmd_tx, mut cmd_rx) = mpsc::unbounded_channel::<EngineCmd>();
    *engine.cmd_tx.lock().unwrap() = Some(cmd_tx);

    let address = format!("{}:{}", host_str, port);

    get_runtime().spawn(async move {
        engine.call_kotlin_string("onStatusChanged", "Membangun Identitas & Koneksi...");

        let identity = Identity::create();

        let mut opts = ConnectOptions::new(address)
            .identity(identity)
            .name(nick_str);

        if !pass_str.is_empty() {
            opts = opts.password(pass_str);
        }
        if !chan_str.is_empty() {
            opts = opts.channel(chan_str);
        }

        let mut con = match opts.connect() {
            Ok(c) => c,
            Err(e) => {
                engine.is_connected.store(false, Ordering::SeqCst);
                engine.call_kotlin_string("onConnectionError", &format!("Gagal terhubung: {:?}", e));
                return;
            }
        };

        engine.is_connected.store(true, Ordering::SeqCst);
        engine.call_kotlin_void("onConnected", "()V", &[]);

        let logger = Logger::root(Discard, o!());
        let mut audio_handler = AudioHandler::<()>::new(logger);
        let mut opus_encoder = Encoder::new(SampleRate::Hz48000, Channels::Mono, Application::Voip).ok();
        let mut opus_out_buf = vec![0u8; 512];
        let mut audio_tick = tokio::time::interval(std::time::Duration::from_millis(20));

        loop {
            tokio::select! {
                item = con.next() => {
                    match item {
                        Some(Ok(StreamItem::BookEvents(_events))) => {
                            if let Ok(state) = con.get_state() {
                                let mut chan_list = Vec::new();
                                for (cid, ch) in &state.channels {
                                    chan_list.push(format!("{}|{}|{}", cid.0, ch.name, if ch.has_password { "1" } else { "0" }));
                                }
                                engine.call_kotlin_string("onChannelsUpdated", &chan_list.join("\n"));

                                let mut user_list = Vec::new();
                                for (_clid, cl) in &state.clients {
                                    user_list.push(format!("{}|{}", cl.name, cl.channel.0));
                                }
                                engine.call_kotlin_string("onClientsUpdated", &user_list.join("\n"));
                            }
                        }
                        Some(Ok(StreamItem::Audio(packet))) => {
                            let from_id = match packet.data().data() {
                                AudioData::S2C { from, .. } | AudioData::S2CWhisper { from, .. } => Some(*from),
                                _ => None,
                            };
                            if let (Some(from), Ok(state)) = (from_id, con.get_state()) {
                                if let Some(cl) = state.clients.get(&tsclientlib::ClientId(from)) {
                                    engine.call_kotlin_string("onSpeakerChanged", &cl.name);
                                }
                            }
                            let _ = audio_handler.handle_packet((), packet);
                        }
                        Some(Ok(StreamItem::MessageEvent(msg))) => {
                            let text_debug = format!("{:?}", msg);
                            if text_debug.contains("TextMessage") {
                                engine.call_kotlin_string("onChatReceived", &text_debug);
                            }
                        }
                        Some(Err(e)) => {
                            engine.call_kotlin_string("onConnectionError", &format!("Koneksi terputus: {:?}", e));
                            break;
                        }
                        None => break,
                        _ => {}
                    }
                }
                _ = audio_tick.tick() => {
                    let mut out_buf = [0i16; 960 * 2];
                    let samples_read = audio_handler.fill_buffer(&mut out_buf);
                    if samples_read > 0 {
                        let boost = *engine.rx_boost.lock().unwrap();
                        let mut mono = Vec::with_capacity(samples_read / 2);
                        for i in (0..samples_read).step_by(2) {
                            let scaled = (out_buf[i] as f32 * boost).clamp(-32768.0, 32767.0) as i16;
                            mono.push(scaled);
                        }
                        engine.call_kotlin_audio(&mono);
                    }
                }
                cmd = cmd_rx.recv() => {
                    match cmd {
                        Some(EngineCmd::Disconnect) | None => {
                            let _ = con.disconnect(DisconnectOptions::default());
                            break;
                        }
                        Some(EngineCmd::SendAudio(pcm)) => {
                            if engine.is_talking.load(Ordering::SeqCst) {
                                let gain = *engine.tx_gain.lock().unwrap();
                                let gained: Vec<i16> = pcm.iter()
                                    .map(|&s| (s as f32 * gain).clamp(-32768.0, 32767.0) as i16)
                                    .collect();
                                if let Some(ref mut enc) = opus_encoder {
                                    if let Ok(encoded_len) = enc.encode(&gained, &mut opus_out_buf) {
                                        let pkt = OutAudio::new(
                                            AudioData::C2S {
                                                id: 0,
                                                codec: CodecType::OpusVoice,
                                                data: &opus_out_buf[..encoded_len],
                                            }
                                        );
                                        let _ = con.send_audio(pkt);
                                    }
                                }
                            }
                        }
                        Some(EngineCmd::JoinChannel(cid, pass)) => {
                            if let Ok(state) = con.get_state() {
                                let own_id = state.own_client;
                                if let Some(own) = state.clients.get(&own_id) {
                                    let _ = own.move_to(ChannelId(cid), if pass.is_empty() { None } else { Some(&pass) }).send(&mut con);
                                }
                            }
                        }
                        Some(EngineCmd::SendText(msg)) => {
                            let _ = con.send_message(MessageTarget::Channel, &msg).send(&mut con);
                        }
                    }
                }
            }
        }

        engine.is_connected.store(false, Ordering::SeqCst);
        engine.call_kotlin_void("onDisconnected", "()V", &[]);
    });

    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn Java_com_example_ts3poc_Ts3NativeBridge_nativeDisconnect(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Some(engine) = ENGINE.get() {
        if let Some(tx) = engine.cmd_tx.lock().unwrap().as_ref() {
            let _ = tx.send(EngineCmd::Disconnect);
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_ts3poc_Ts3NativeBridge_nativeSetTalking(
    _env: JNIEnv,
    _class: JClass,
    talking: jboolean,
) {
    if let Some(engine) = ENGINE.get() {
        engine.is_talking.store(talking == JNI_TRUE, Ordering::SeqCst);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_ts3poc_Ts3NativeBridge_nativeSetTxGain(
    _env: JNIEnv,
    _class: JClass,
    gain: jfloat,
) {
    if let Some(engine) = ENGINE.get() {
        *engine.tx_gain.lock().unwrap() = gain;
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_ts3poc_Ts3NativeBridge_nativeSetRxBoost(
    _env: JNIEnv,
    _class: JClass,
    boost: jfloat,
) {
    if let Some(engine) = ENGINE.get() {
        *engine.rx_boost.lock().unwrap() = boost;
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_ts3poc_Ts3NativeBridge_nativePushMicPcm(
    env: JNIEnv,
    _class: JClass,
    pcm: jni::sys::jshortArray,
) {
    if let Some(engine) = ENGINE.get() {
        if !engine.is_talking.load(Ordering::SeqCst) {
            return;
        }
        let jarr = unsafe { jni::objects::JPrimitiveArray::from_raw(pcm) };
        if let Ok(len) = env.get_array_length(&jarr) {
            let mut buf = vec![0i16; len as usize];
            if env.get_short_array_region(&jarr, 0, &mut buf).is_ok() {
                if let Some(tx) = engine.cmd_tx.lock().unwrap().as_ref() {
                    let _ = tx.send(EngineCmd::SendAudio(buf));
                }
            }
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_ts3poc_Ts3NativeBridge_nativeJoinChannel(
    mut env: JNIEnv,
    _class: JClass,
    channel_id: jlong,
    password: JString,
) {
    if let Some(engine) = ENGINE.get() {
        let pass_str: String = env.get_string(&password).map(|s| s.into()).unwrap_or_default();
        if let Some(tx) = engine.cmd_tx.lock().unwrap().as_ref() {
            let _ = tx.send(EngineCmd::JoinChannel(channel_id as u64, pass_str));
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_ts3poc_Ts3NativeBridge_nativeSendTextMessage(
    mut env: JNIEnv,
    _class: JClass,
    message: JString,
) {
    if let Some(engine) = ENGINE.get() {
        let msg_str: String = env.get_string(&message).map(|s| s.into()).unwrap_or_default();
        if let Some(tx) = engine.cmd_tx.lock().unwrap().as_ref() {
            let _ = tx.send(EngineCmd::SendText(msg_str));
        }
    }
}

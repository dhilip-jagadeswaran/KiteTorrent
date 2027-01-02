use jni::EnvUnowned;
use jni::objects::{JClass, JObject};
use jni::sys::{jboolean, jobject};

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_thelinuxdev_kitetorrent_NativeTls_nativeInit(
    mut env: EnvUnowned<'_>,
    _class: JClass<'_>,
    context: jobject,
) -> jboolean {
    if context.is_null() {
        return false;
    }
    let outcome = env.with_env(|env| -> Result<(), jni::errors::Error> {
        let context_obj = unsafe { JObject::from_raw(env, context) };
        rustls_platform_verifier::android::init_with_env(env, context_obj)
    });
    let ok = matches!(outcome.into_outcome(), jni::Outcome::Ok(()));
    if ok {
        TLS_READY.store(true, std::sync::atomic::Ordering::SeqCst);
    }
    ok
}

/// HTTPS requests panic inside rustls-platform-verifier until this is set.
pub static TLS_READY: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

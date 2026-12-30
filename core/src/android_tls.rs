use jni::objects::{JClass, JObject};
use jni::sys::{jboolean, jobject};
use jni::EnvUnowned;

#[no_mangle]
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
    matches!(outcome.into_outcome(), jni::Outcome::Ok(()))
}

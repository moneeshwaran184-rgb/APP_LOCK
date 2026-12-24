#include <jni.h>
#include <openssl/evp.h>
#include <openssl/mem.h>
#include <array>

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_quietlock_PinKdf_deriveNative(JNIEnv* env, jobject, jbyteArray password, jbyteArray salt) {
 if(password == nullptr || salt == nullptr) return nullptr;
 const jsize length=env->GetArrayLength(password);
 if(length < 4 || length > 6 || env->GetArrayLength(salt) != 16) {
  env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),"Invalid PIN derivation input");return nullptr;
 }
 std::array<char,6> pin{};
 std::array<uint8_t,16> salt_bytes{};
 std::array<uint8_t,32> output{};
 env->GetByteArrayRegion(password,0,length,reinterpret_cast<jbyte*>(pin.data()));
 env->GetByteArrayRegion(salt,0,16,reinterpret_cast<jbyte*>(salt_bytes.data()));
 if(env->ExceptionCheck()){OPENSSL_cleanse(pin.data(),pin.size());return nullptr;}
 // Existing credential format: PBKDF2-HMAC-SHA256, 210000 iterations, 256 bits.
 const int ok=PKCS5_PBKDF2_HMAC(pin.data(),length,salt_bytes.data(),salt_bytes.size(),210000,EVP_sha256(),output.size(),output.data());
 OPENSSL_cleanse(pin.data(),pin.size());
 if(ok != 1){OPENSSL_cleanse(output.data(),output.size());env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),"PIN verification unavailable");return nullptr;}
 jbyteArray result=env->NewByteArray(output.size());
 if(result != nullptr)env->SetByteArrayRegion(result,0,output.size(),reinterpret_cast<const jbyte*>(output.data()));
 OPENSSL_cleanse(output.data(),output.size());
 return result;
}

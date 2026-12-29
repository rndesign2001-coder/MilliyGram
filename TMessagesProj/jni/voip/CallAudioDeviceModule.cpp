#include "CallAudioDeviceModule.h"

#include <tgnet/FileLog.h>

#include "sdk/android/native_api/audio_device_module/audio_device_android.h"
#include "sdk/android/native_api/jni/jvm.h"
#include "api/make_ref_counted.h"
#include "api/environment/environment.h"
#include "api/environment/environment_factory.h"

#include <atomic>

// The modules come through public WebRTC sdk APIs only (audio_device_android.h, JavaAudioDeviceModule.getNative), so
// nothing here patches the WebRTC tree.

namespace tgvoip {

namespace {

jclass callAudioDeviceClass = nullptr;
jmethodID createJavaModuleMethod = nullptr;
jmethodID isAudioThreadLeftMethod = nullptr;

// True if the Java audio thread was still inside the module when the stop made on this thread gave up waiting for it.
bool IsAudioThreadLeftInNative() {
    if (!callAudioDeviceClass || !isAudioThreadLeftMethod) {
        return false;
    }
    JNIEnv *jni = webrtc::AttachCurrentThreadIfNeeded();
    const jboolean result = jni->CallStaticBooleanMethod(callAudioDeviceClass, isAudioThreadLeftMethod);
    if (jni->ExceptionCheck()) {
        jni->ExceptionClear();
        return false;
    }
    return result == JNI_TRUE;
}

// Stands between the module's audio threads and the call engine. An audio thread that comes late, after the stop, gets
// no samples: then the sdk copies nothing to its Java buffer, whose address it has forgotten by that time.
class CallAudioTransport final : public webrtc::AudioTransport {
public:
    ~CallAudioTransport() override = default;

    void SetTarget(webrtc::AudioTransport *target) { _target = target; }
    void SetPlaying(bool playing) { _playing = playing; }

    int32_t RecordedDataIsAvailable(const void *audioSamples, size_t nSamples, size_t nBytesPerSample, size_t nChannels,
                                    uint32_t samplesPerSec, uint32_t totalDelayMS, int32_t clockDrift, uint32_t currentMicLevel,
                                    bool keyPressed, uint32_t &newMicLevel, std::optional<int64_t> estimatedCaptureTimeNS) override {
        webrtc::AudioTransport *target = _target;
        if (!target) {
            newMicLevel = 0;
            return 0;
        }
        return target->RecordedDataIsAvailable(audioSamples, nSamples, nBytesPerSample, nChannels, samplesPerSec, totalDelayMS,
                                               clockDrift, currentMicLevel, keyPressed, newMicLevel, estimatedCaptureTimeNS);
    }

    int32_t NeedMorePlayData(size_t nSamples, size_t nBytesPerSample, size_t nChannels, uint32_t samplesPerSec, void *audioSamples,
                             size_t &nSamplesOut, int64_t *elapsed_time_ms, int64_t *ntp_time_ms) override {
        webrtc::AudioTransport *target = _target;
        nSamplesOut = 0;
        if (!target || !_playing) {
            return 0;
        }
        const int32_t result = target->NeedMorePlayData(nSamples, nBytesPerSample, nChannels, samplesPerSec, audioSamples,
                                                        nSamplesOut, elapsed_time_ms, ntp_time_ms);
        if (!_playing) {
            nSamplesOut = 0;
        }
        return result;
    }

    void PullRenderData(int bits_per_sample, int sample_rate, size_t number_of_channels, size_t number_of_frames, void *audio_data,
                        int64_t *elapsed_time_ms, int64_t *ntp_time_ms) override {
        webrtc::AudioTransport *target = _target;
        if (target) {
            target->PullRenderData(bits_per_sample, sample_rate, number_of_channels, number_of_frames, audio_data, elapsed_time_ms, ntp_time_ms);
        }
    }

private:
    std::atomic<webrtc::AudioTransport *> _target{nullptr};
    std::atomic<bool> _playing{false};
};

// Forwards to an sdk ADM, but answers the calls the sdk ADM treats as unreachable (RTC_CHECK_NOTREACHED, a crash)
// the way the old Android ADM did: tgcalls makes some of them, e.g. SetRecordingDevice(kDefaultCommunicationDevice)
// on every call start (AudioDeviceHelper).
//
// It also keeps the sdk ADM from being destroyed under its own audio thread. The sdk waits 2 s for that thread at a stop
// and then destroys the audio buffer anyway ("pthread_mutex_lock called on a destroyed mutex" at the end of a call on
// slow phones). Here such a module is left alive for good: a few KB, once in a long while.
class CallAudioDeviceModuleProxy : public webrtc::AudioDeviceModule {
public:
    explicit CallAudioDeviceModuleProxy(webrtc::scoped_refptr<webrtc::AudioDeviceModule> impl) : _impl(std::move(impl)), _transport(new CallAudioTransport()) {
    }

    ~CallAudioDeviceModuleProxy() override {
        // the sdk ADM destroys its audio buffer before it stops its threads, so it must be stopped by now
        Terminate();
        if (!_threadLeft) {
            delete _transport;
        }
    }

    int32_t ActiveAudioLayer(AudioLayer *audioLayer) const override { return _impl->ActiveAudioLayer(audioLayer); }
    int32_t RegisterAudioCallback(webrtc::AudioTransport *audioCallback) override {
        if (!_impl->Initialized()) {
            // the sdk ADM has no audio buffer yet, or no more
            _transport->SetTarget(nullptr);
            return audioCallback ? -1 : 0;
        }
        const int32_t result = _impl->RegisterAudioCallback(audioCallback ? _transport : nullptr);
        if (!audioCallback || result == 0) {
            _transport->SetTarget(audioCallback);
        }
        return result;
    }
    int32_t Init() override {
        if (_threadLeft) {
            return -1;
        }
        // tgcalls and the voice engine both call it; the second call would only replace the audio buffer
        return _impl->Initialized() ? 0 : _impl->Init();
    }
    int32_t Terminate() override {
        if (!_impl->Initialized() || _closed) {
            return 0;
        }
        StopPlayout();
        StopRecording();
        if (_threadLeft) {
            _closed = true;
            _transport->SetTarget(nullptr);
            return 0;
        }
        return _impl->Terminate();
    }
    bool Initialized() const override { return !_closed && _impl->Initialized(); }

    // device selection goes through Android APIs: names are empty, the Windows defaults are accepted and ignored
    int16_t PlayoutDevices() override { return _impl->PlayoutDevices(); }
    int16_t RecordingDevices() override { return _impl->RecordingDevices(); }
    int32_t PlayoutDeviceName(uint16_t index, char name[webrtc::kAdmMaxDeviceNameSize], char guid[webrtc::kAdmMaxGuidSize]) override {
        return EmptyDeviceName(name, guid);
    }
    int32_t RecordingDeviceName(uint16_t index, char name[webrtc::kAdmMaxDeviceNameSize], char guid[webrtc::kAdmMaxGuidSize]) override {
        return EmptyDeviceName(name, guid);
    }
    int32_t SetPlayoutDevice(uint16_t index) override { return _impl->SetPlayoutDevice(index); }
    int32_t SetPlayoutDevice(WindowsDeviceType device) override { return 0; }
    int32_t SetRecordingDevice(uint16_t index) override { return _impl->SetRecordingDevice(index); }
    int32_t SetRecordingDevice(WindowsDeviceType device) override { return 0; }

    int32_t PlayoutIsAvailable(bool *available) override { return _impl->PlayoutIsAvailable(available); }
    int32_t InitPlayout() override { return _closed ? -1 : _impl->InitPlayout(); }
    bool PlayoutIsInitialized() const override { return _impl->PlayoutIsInitialized(); }
    int32_t RecordingIsAvailable(bool *available) override { return _impl->RecordingIsAvailable(available); }
    int32_t InitRecording() override { return _closed ? -1 : _impl->InitRecording(); }
    bool RecordingIsInitialized() const override { return _impl->RecordingIsInitialized(); }
    int32_t StartPlayout() override {
        if (_closed) {
            return -1;
        }
        _transport->SetPlaying(true); // before the audio thread starts
        const int32_t result = _impl->StartPlayout();
        if (result != 0) {
            _transport->SetPlaying(false);
        }
        return result;
    }
    int32_t StopPlayout() override {
        if (!_impl->Playing()) {
            return _impl->StopPlayout();
        }
        _transport->SetPlaying(false);
        const int32_t result = _impl->StopPlayout();
        CheckThreadLeft();
        return result;
    }
    bool Playing() const override { return _impl->Playing(); }
    int32_t StartRecording() override { return _closed ? -1 : _impl->StartRecording(); }
    int32_t StopRecording() override {
        if (!_impl->Recording()) {
            return _impl->StopRecording();
        }
        const int32_t result = _impl->StopRecording();
        CheckThreadLeft();
        return result;
    }
    bool Recording() const override { return _impl->Recording(); }

    int32_t InitSpeaker() override { return _impl->InitSpeaker(); }
    bool SpeakerIsInitialized() const override { return _impl->SpeakerIsInitialized(); }
    int32_t InitMicrophone() override { return _impl->InitMicrophone(); }
    bool MicrophoneIsInitialized() const override { return _impl->MicrophoneIsInitialized(); }

    int32_t SpeakerVolumeIsAvailable(bool *available) override { return _impl->SpeakerVolumeIsAvailable(available); }
    int32_t SetSpeakerVolume(uint32_t volume) override { return _impl->SetSpeakerVolume(volume); }
    int32_t SpeakerVolume(uint32_t *volume) const override { return _impl->SpeakerVolume(volume); }
    int32_t MaxSpeakerVolume(uint32_t *maxVolume) const override { return _impl->MaxSpeakerVolume(maxVolume); }
    int32_t MinSpeakerVolume(uint32_t *minVolume) const override { return _impl->MinSpeakerVolume(minVolume); }

    // no microphone volume, no ADM-level mute (mute goes through the engine and CallAudioDevice)
    int32_t MicrophoneVolumeIsAvailable(bool *available) override { return _impl->MicrophoneVolumeIsAvailable(available); }
    int32_t SetMicrophoneVolume(uint32_t volume) override { return -1; }
    int32_t MicrophoneVolume(uint32_t *volume) const override { return -1; }
    int32_t MaxMicrophoneVolume(uint32_t *maxVolume) const override { return -1; }
    int32_t MinMicrophoneVolume(uint32_t *minVolume) const override { return -1; }
    int32_t SpeakerMuteIsAvailable(bool *available) override { return Unavailable(available); }
    int32_t SetSpeakerMute(bool enable) override { return -1; }
    int32_t SpeakerMute(bool *enabled) const override { return -1; }
    int32_t MicrophoneMuteIsAvailable(bool *available) override { return Unavailable(available); }
    int32_t SetMicrophoneMute(bool enable) override { return -1; }
    int32_t MicrophoneMute(bool *enabled) const override { return -1; }

    int32_t StereoPlayoutIsAvailable(bool *available) const override { return _impl->StereoPlayoutIsAvailable(available); }
    int32_t SetStereoPlayout(bool enable) override { return _impl->SetStereoPlayout(enable); }
    int32_t StereoPlayout(bool *enabled) const override { return _impl->StereoPlayout(enabled); }
    int32_t StereoRecordingIsAvailable(bool *available) const override { return _impl->StereoRecordingIsAvailable(available); }
    int32_t SetStereoRecording(bool enable) override { return _impl->SetStereoRecording(enable); }
    int32_t StereoRecording(bool *enabled) const override { return _impl->StereoRecording(enabled); }
    int32_t PlayoutDelay(uint16_t *delayMS) const override { return _impl->PlayoutDelay(delayMS); }

    bool BuiltInAECIsAvailable() const override { return _impl->BuiltInAECIsAvailable(); }
    bool BuiltInAGCIsAvailable() const override { return false; }
    bool BuiltInNSIsAvailable() const override { return _impl->BuiltInNSIsAvailable(); }
    int32_t EnableBuiltInAEC(bool enable) override { return _impl->EnableBuiltInAEC(enable); }
    int32_t EnableBuiltInAGC(bool enable) override { return -1; }
    int32_t EnableBuiltInNS(bool enable) override { return _impl->EnableBuiltInNS(enable); }

    int32_t GetPlayoutUnderrunCount() const override { return _impl->GetPlayoutUnderrunCount(); }
    std::optional<Stats> GetStats() const override { return _impl->GetStats(); }

private:
    void CheckThreadLeft() {
        if (IsAudioThreadLeftInNative() && !_threadLeft) {
            DEBUG_E("CallAudioDevice: the audio thread did not stop in time, its module stays in memory");
            _threadLeft = true;
            _impl->AddRef(); // never released, like _transport
        }
    }

    static int32_t EmptyDeviceName(char *name, char *guid) {
        if (name) {
            name[0] = 0;
        }
        if (guid) {
            guid[0] = 0;
        }
        return 0;
    }

    static int32_t Unavailable(bool *available) {
        if (available) {
            *available = false;
        }
        return 0;
    }

    const webrtc::scoped_refptr<webrtc::AudioDeviceModule> _impl;
    CallAudioTransport *const _transport;
    bool _threadLeft = false;
    bool _closed = false;
};

webrtc::scoped_refptr<webrtc::AudioDeviceModule> WrapSdkModule(webrtc::scoped_refptr<webrtc::AudioDeviceModule> module) {
    if (!module) {
        return nullptr;
    }
    return webrtc::make_ref_counted<CallAudioDeviceModuleProxy>(std::move(module));
}

webrtc::scoped_refptr<webrtc::AudioDeviceModule> CreateJavaModule(const webrtc::Environment &env) {
    if (!callAudioDeviceClass || !createJavaModuleMethod) {
        return nullptr;
    }
    JNIEnv *jni = webrtc::AttachCurrentThreadIfNeeded();
    // JavaAudioDeviceModule.getNative(webrtcEnvRef) reads the environment during the call only
    const jlong pointer = jni->CallStaticLongMethod(callAudioDeviceClass, createJavaModuleMethod, (jlong) &env);
    if (jni->ExceptionCheck()) {
        jni->ExceptionDescribe();
        jni->ExceptionClear();
        return nullptr;
    }
    if (!pointer) {
        return nullptr;
    }
    auto *module = reinterpret_cast<webrtc::AudioDeviceModule *>(pointer);
    webrtc::scoped_refptr<webrtc::AudioDeviceModule> result(module);
    module->Release();
    return result;
}

webrtc::scoped_refptr<webrtc::AudioDeviceModule> CreateOpenSLESModule(const webrtc::Environment &env) {
    return webrtc::CreateAndroidAudioDeviceModule(env, webrtc::AudioDeviceModule::kAndroidOpenSLESAudio);
}

} // namespace

void InitCallAudioDevice(JNIEnv *env) {
    if (callAudioDeviceClass) {
        return;
    }
    jclass localClass = env->FindClass("org/telegram/messenger/voip/CallAudioDevice");
    if (!localClass) {
        env->ExceptionClear();
        DEBUG_E("CallAudioDevice: class not found");
        return;
    }
    createJavaModuleMethod = env->GetStaticMethodID(localClass, "createJavaModule", "(J)J");
    if (!createJavaModuleMethod) {
        env->ExceptionClear();
        env->DeleteLocalRef(localClass);
        DEBUG_E("CallAudioDevice: createJavaModule not found");
        return;
    }
    isAudioThreadLeftMethod = env->GetStaticMethodID(localClass, "isAudioThreadLeftInNative", "()Z");
    if (!isAudioThreadLeftMethod) {
        env->ExceptionClear();
        DEBUG_E("CallAudioDevice: isAudioThreadLeftInNative not found");
    }
    callAudioDeviceClass = static_cast<jclass>(env->NewGlobalRef(localClass));
    env->DeleteLocalRef(localClass);
}

AudioDeviceModuleFactory CreateCallAudioDeviceModuleFactory(int mode) {
    // tgcalls creates no ADM of its own on Android since WebRTC M159: every call's one comes from here
    return [mode](webrtc::TaskQueueFactory *taskQueueFactory) -> webrtc::scoped_refptr<webrtc::AudioDeviceModule> {
        // the modules take what they need from the environment; the task queue factory belongs to the call
        const webrtc::Environment env = webrtc::CreateEnvironment(taskQueueFactory);
        const bool openSLESFirst = static_cast<CallAudioDeviceMode>(mode) == CallAudioDeviceMode::OpenSLES;
        for (int attempt = 0; attempt < 2; attempt++) {
            const bool openSLES = openSLESFirst == (attempt == 0);
            webrtc::scoped_refptr<webrtc::AudioDeviceModule> result = WrapSdkModule(openSLES ? CreateOpenSLESModule(env) : CreateJavaModule(env));
            DEBUG_D("CallAudioDevice: %s ADM %s", openSLES ? "opensles" : "java", result ? "created" : "failed");
            if (result) {
                return result;
            }
        }
        return nullptr;
    };
}

} // namespace tgvoip

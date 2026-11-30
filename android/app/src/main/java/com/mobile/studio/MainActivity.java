package com.mobile.studio.redfox;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import com.getcapacitor.BridgeActivity;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends BridgeActivity {
    private static final int AI_PERMISSION_REQUEST_CODE = 1001;

    private ValueCallback<Uri[]> filePathCallback;
    private Uri cameraImageUri;
    private ActivityResultLauncher<Intent> fileChooserLauncher;

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private AudioManager audioManager;
    private WebView activeWebView;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        this.audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        // 1. Register modern AndroidX File & Camera Chooser Launcher (fixes <input type="file"> in APK)
        this.fileChooserLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (filePathCallback == null) {
                    return;
                }
                Uri[] results = null;
                if (result.getResultCode() == Activity.RESULT_OK) {
                    Intent data = result.getData();
                    if (data != null) {
                        if (data.getClipData() != null) {
                            ClipData clipData = data.getClipData();
                            int count = clipData.getItemCount();
                            results = new Uri[count];
                            for (int i = 0; i < count; i++) {
                                results[i] = clipData.getItemAt(i).getUri();
                            }
                        } else if (data.getData() != null) {
                            results = new Uri[] { data.getData() };
                        } else if (cameraImageUri != null) {
                            results = new Uri[] { cameraImageUri };
                        }
                    } else if (cameraImageUri != null) {
                        results = new Uri[] { cameraImageUri };
                    }
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
                cameraImageUri = null;
            }
        );

        // 2. Initialize Native Android TextToSpeech routed to Loudspeaker (fixes silent Voice Mode replies)
        initNativeTts();

        // 3. Request runtime permissions needed for Voice Mode, Speaker, Camera & File/Image Uploads
        requestAppRuntimePermissions();

        // 4. Configure WebView for File Upload, WebRTC Voice + Camera, Speaker TTS Bridge & Gboard Paste
        try {
            WebView webView = this.bridge != null ? this.bridge.getWebView() : null;
            if (webView != null) {
                this.activeWebView = webView;
                WebSettings settings = webView.getSettings();
                settings.setJavaScriptEnabled(true);
                settings.setDomStorageEnabled(true);
                settings.setDatabaseEnabled(true);
                settings.setMediaPlaybackRequiresUserGesture(false);
                settings.setAllowFileAccess(true);
                settings.setAllowContentAccess(true);
                settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

                webView.setFocusable(true);
                webView.setFocusableInTouchMode(true);

                // Expose Native Speaker & TextToSpeech Bridge to window.AndroidTTS
                webView.addJavascriptInterface(new AndroidTtsBridge(), "AndroidTTS");

                webView.setWebChromeClient(new WebChromeClient() {
                    @Override
                    public void onPermissionRequest(final PermissionRequest request) {
                        MainActivity.this.runOnUiThread(() -> {
                            forceLoudspeakerIfNoHeadset();
                            request.grant(request.getResources());
                        });
                    }

                    @Override
                    public void onGeolocationPermissionsShowPrompt(
                        String origin,
                        GeolocationPermissions.Callback callback
                    ) {
                        callback.invoke(origin, true, false);
                    }

                    @Override
                    public boolean onShowFileChooser(
                        WebView view,
                        ValueCallback<Uri[]> callback,
                        FileChooserParams fileChooserParams
                    ) {
                        if (filePathCallback != null) {
                            filePathCallback.onReceiveValue(null);
                            filePathCallback = null;
                        }
                        filePathCallback = callback;
                        return launchNativeFileChooser(fileChooserParams);
                    }
                });
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void requestAppRuntimePermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return;
        }
        List<String> candidates = new ArrayList<>();
        candidates.add(Manifest.permission.RECORD_AUDIO);
        candidates.add(Manifest.permission.MODIFY_AUDIO_SETTINGS);
        candidates.add(Manifest.permission.CAMERA);

        if (Build.VERSION.SDK_INT >= 33) {
            candidates.add("android.permission.READ_MEDIA_IMAGES");
            candidates.add("android.permission.READ_MEDIA_VIDEO");
            candidates.add("android.permission.READ_MEDIA_AUDIO");
        } else {
            candidates.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }

        List<String> toRequest = new ArrayList<>();
        for (String perm : candidates) {
            try {
                if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                    toRequest.add(perm);
                }
            } catch (Exception ignored) {
            }
        }

        if (!toRequest.isEmpty()) {
            ActivityCompat.requestPermissions(
                this,
                toRequest.toArray(new String[0]),
                AI_PERMISSION_REQUEST_CODE
            );
        }
    }

    private boolean launchNativeFileChooser(WebChromeClient.FileChooserParams params) {
        try {
            String[] rawAcceptTypes = params != null ? params.getAcceptTypes() : new String[0];
            List<String> mimeTypes = normalizeAcceptTypes(rawAcceptTypes);

            Intent contentIntent = new Intent(Intent.ACTION_GET_CONTENT);
            contentIntent.addCategory(Intent.CATEGORY_OPENABLE);

            if (mimeTypes.isEmpty()) {
                contentIntent.setType("*/*");
            } else if (mimeTypes.size() == 1) {
                contentIntent.setType(mimeTypes.get(0));
            } else {
                contentIntent.setType("*/*");
                contentIntent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toArray(new String[0]));
            }

            if (params != null && params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                contentIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }

            boolean allowsImages = mimeTypes.isEmpty();
            for (String m : mimeTypes) {
                if (m.equals("*/*") || m.startsWith("image/")) {
                    allowsImages = true;
                    break;
                }
            }

            Intent cameraIntent = null;
            cameraImageUri = null;
            if (allowsImages) {
                cameraIntent = createCameraCaptureIntent();
            }

            if (params != null && params.isCaptureEnabled() && cameraIntent != null) {
                fileChooserLauncher.launch(cameraIntent);
                return true;
            }

            Intent chooser = Intent.createChooser(contentIntent, "Select Image or File");
            if (cameraIntent != null) {
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[] { cameraIntent });
            }
            fileChooserLauncher.launch(chooser);
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(null);
                filePathCallback = null;
            }
            return false;
        }
    }

    private Intent createCameraCaptureIntent() {
        try {
            Intent takePictureIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            File photoFile = createTempImageFile();
            if (photoFile != null) {
                cameraImageUri = FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".fileprovider",
                    photoFile
                );
                takePictureIntent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
                takePictureIntent.addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                );
                return takePictureIntent;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    private File createTempImageFile() throws IOException {
        String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String imageFileName = "IMG_" + timeStamp + "_";
        File storageDir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        if (storageDir == null) {
            storageDir = getCacheDir();
        }
        if (!storageDir.exists()) {
            storageDir.mkdirs();
        }
        return File.createTempFile(imageFileName, ".jpg", storageDir);
    }

    private List<String> normalizeAcceptTypes(String[] rawTypes) {
        List<String> result = new ArrayList<>();
        if (rawTypes == null) {
            return result;
        }
        MimeTypeMap mimeMap = MimeTypeMap.getSingleton();
        for (String entry : rawTypes) {
            if (entry == null) continue;
            String[] parts = entry.split(",");
            for (String raw : parts) {
                String t = raw.trim().toLowerCase(Locale.US);
                if (t.isEmpty()) continue;
                if (t.startsWith(".")) {
                    String ext = t.substring(1);
                    String mapped = mimeMap.getMimeTypeFromExtension(ext);
                    if (mapped != null && !mapped.isEmpty()) {
                        if (!result.contains(mapped)) result.add(mapped);
                    } else if (ext.equals("jpg") || ext.equals("jpeg")) {
                        if (!result.contains("image/jpeg")) result.add("image/jpeg");
                    } else if (ext.equals("png")) {
                        if (!result.contains("image/png")) result.add("image/png");
                    } else if (ext.equals("webp")) {
                        if (!result.contains("image/webp")) result.add("image/webp");
                    } else if (ext.equals("pdf")) {
                        if (!result.contains("application/pdf")) result.add("application/pdf");
                    }
                } else if (t.contains("/")) {
                    if (!result.contains(t)) result.add(t);
                }
            }
        }
        return result;
    }

    private void initNativeTts() {
        try {
            tts = new TextToSpeech(getApplicationContext(), status -> {
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build();
                        tts.setAudioAttributes(attrs);
                    }
                    int langResult = tts.setLanguage(Locale.getDefault());
                    if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.US);
                    }
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override
                        public void onStart(String utteranceId) {
                            dispatchTtsEvent("start", utteranceId);
                        }

                        @Override
                        public void onDone(String utteranceId) {
                            dispatchTtsEvent("end", utteranceId);
                        }

                        @Override
                        public void onError(String utteranceId) {
                            dispatchTtsEvent("error", utteranceId);
                        }
                    });
                }
            });
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void dispatchTtsEvent(String eventType, String utteranceId) {
        if (activeWebView == null) return;
        final String safeId = utteranceId == null ? "" : utteranceId.replace("'", "");
        final String js = "if(window.__apkTtsEvent){window.__apkTtsEvent('" + eventType + "','" + safeId + "');}";
        activeWebView.post(() -> activeWebView.evaluateJavascript(js, null));
    }

    private boolean isExternalAudioConnected() {
        if (audioManager == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            AudioDeviceInfo[] devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            for (AudioDeviceInfo dev : devices) {
                int type = dev.getType();
                if (
                    type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    type == AudioDeviceInfo.TYPE_USB_HEADSET
                ) {
                    return true;
                }
            }
            return false;
        }
        return audioManager.isWiredHeadsetOn() || audioManager.isBluetoothA2dpOn() || audioManager.isBluetoothScoOn();
    }

    @SuppressWarnings("deprecation")
    private void forceLoudspeakerIfNoHeadset() {
        if (audioManager == null) return;
        try {
            // Request media/speech audio focus so WebView / TTS output is never muted
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
                AudioFocusRequest focusRequest = new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
                    .setAudioAttributes(attrs)
                    .build();
                audioManager.requestAudioFocus(focusRequest);
            } else {
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                );
            }

            if (isExternalAudioConnected()) {
                return;
            }

            // Route communication/voice audio out of the loud main speaker instead of the quiet earpiece
            audioManager.setSpeakerphoneOn(true);

            // Android 12+ (API 31+) communication device routing via reflection for cross-SDK compatibility
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    Method getDevicesMethod = AudioManager.class.getMethod("getAvailableCommunicationDevices");
                    Object devicesObj = getDevicesMethod.invoke(audioManager);
                    if (devicesObj instanceof List<?>) {
                        List<?> devices = (List<?>) devicesObj;
                        for (Object device : devices) {
                            if (device instanceof AudioDeviceInfo) {
                                AudioDeviceInfo info = (AudioDeviceInfo) device;
                                if (info.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                                    Method setDevMethod = AudioManager.class.getMethod(
                                        "setCommunicationDevice",
                                        AudioDeviceInfo.class
                                    );
                                    setDevMethod.invoke(audioManager, info);
                                    break;
                                }
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public class AndroidTtsBridge {
        @JavascriptInterface
        public void enableSpeaker() {
            MainActivity.this.runOnUiThread(() -> forceLoudspeakerIfNoHeadset());
        }

        @JavascriptInterface
        public void speak(String text, float rate, float pitch, String lang, String utteranceId) {
            if (text == null || text.trim().isEmpty()) return;
            MainActivity.this.runOnUiThread(() -> {
                forceLoudspeakerIfNoHeadset();
                if (tts != null && ttsReady) {
                    try {
                        if (lang != null && !lang.trim().isEmpty()) {
                            Locale targetLocale = Locale.forLanguageTag(lang.trim());
                            int avail = tts.isLanguageAvailable(targetLocale);
                            if (avail >= TextToSpeech.LANG_AVAILABLE) {
                                tts.setLanguage(targetLocale);
                            }
                        }
                        tts.setSpeechRate(rate > 0.1f ? rate : 1.0f);
                        tts.setPitch(pitch > 0.1f ? pitch : 1.0f);
                        Bundle params = new Bundle();
                        params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
                        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
                        String id = (utteranceId != null && !utteranceId.isEmpty())
                            ? utteranceId
                            : "utt_" + System.currentTimeMillis();
                        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, id);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            });
        }

        @JavascriptInterface
        public void stop() {
            MainActivity.this.runOnUiThread(() -> {
                if (tts != null) {
                    try {
                        tts.stop();
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public boolean isSpeaking() {
            return tts != null && tts.isSpeaking();
        }

        @JavascriptInterface
        public String getVoicesJson() {
            JSONArray arr = new JSONArray();
            try {
                if (tts != null && ttsReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && tts.getVoices() != null) {
                    int count = 0;
                    for (Voice v : tts.getVoices()) {
                        if (count >= 12) break;
                        JSONObject obj = new JSONObject();
                        obj.put("name", v.getName());
                        obj.put("lang", v.getLocale() != null ? v.getLocale().toLanguageTag() : "en-US");
                        obj.put("localService", !v.isNetworkConnectionRequired());
                        arr.put(obj);
                        count++;
                    }
                }
            } catch (Exception ignored) {
            }
            if (arr.length() == 0) {
                try {
                    JSONObject fallback = new JSONObject();
                    fallback.put("name", "Android System Voice");
                    fallback.put("lang", Locale.getDefault().toLanguageTag());
                    fallback.put("localService", true);
                    arr.put(fallback);
                } catch (Exception ignored) {
                }
            }
            return arr.toString();
        }
    }

    @Override
    public void onDestroy() {
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }
}

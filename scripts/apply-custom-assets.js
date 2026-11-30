const fs = require('fs');
const path = require('path');

const rootDir = process.cwd();
const templateDir = path.join(rootDir, 'android-template');
const androidResDir = path.join(rootDir, 'android', 'app', 'src', 'main', 'res');
const androidMainDir = path.join(rootDir, 'android', 'app', 'src', 'main');

console.log('🚀 [Asset Optimizer] Applying custom icon, file upload FileProvider, Speaker TTS & Voice Mode fixes...');

// 1. Locate single master app icon and expand across all Android densities
let iconPath = path.join(templateDir, 'app_icon.png');
if (!fs.existsSync(iconPath)) {
  iconPath = path.join(androidResDir, 'drawable', 'app_icon.png');
}

if (fs.existsSync(iconPath)) {
  console.log('✅ Found master app icon at:', iconPath);
  const iconBuffer = fs.readFileSync(iconPath);

  const densities = [
    'mipmap-mdpi',
    'mipmap-hdpi',
    'mipmap-xhdpi',
    'mipmap-xxhdpi',
    'mipmap-xxxhdpi',
  ];

  densities.forEach((density) => {
    const targetDir = path.join(androidResDir, density);
    if (!fs.existsSync(targetDir)) {
      fs.mkdirSync(targetDir, { recursive: true });
    }
    fs.writeFileSync(path.join(targetDir, 'ic_launcher.png'), iconBuffer);
    fs.writeFileSync(path.join(targetDir, 'ic_launcher_round.png'), iconBuffer);
    fs.writeFileSync(path.join(targetDir, 'ic_launcher_foreground.png'), iconBuffer);
    console.log('  -> Updated ' + density + ' icons');
  });

  const drawableDir = path.join(androidResDir, 'drawable');
  if (!fs.existsSync(drawableDir)) {
    fs.mkdirSync(drawableDir, { recursive: true });
  }
  fs.writeFileSync(path.join(drawableDir, 'app_icon.png'), iconBuffer);
  fs.writeFileSync(path.join(drawableDir, 'ic_launcher.png'), iconBuffer);
  fs.writeFileSync(path.join(drawableDir, 'splash.png'), iconBuffer);

  // Remove Capacitor default vector files that override bitmap launcher icons
  const vectorPathsToRemove = [
    path.join(androidResDir, 'drawable-v24', 'ic_launcher_foreground.xml'),
    path.join(androidResDir, 'drawable', 'ic_launcher_foreground.xml'),
    path.join(androidResDir, 'drawable-v24', 'ic_launcher.xml'),
    path.join(androidResDir, 'drawable', 'ic_launcher.xml'),
  ];

  vectorPathsToRemove.forEach((vecPath) => {
    if (fs.existsSync(vecPath)) {
      try {
        fs.unlinkSync(vecPath);
      } catch (err) {
        console.warn('  ! Note: vector file could not be removed:', err.message);
      }
    }
  });

  // Remove mipmap-anydpi-v26 so Android cleanly displays our custom bitmap launcher icons on all OEMs
  const anydpiDir = path.join(androidResDir, 'mipmap-anydpi-v26');
  if (fs.existsSync(anydpiDir)) {
    try {
      fs.rmSync(anydpiDir, { recursive: true, force: true });
    } catch (err) {
      console.warn('  ! Note on mipmap-anydpi-v26:', err.message);
    }
  }
} else {
  console.warn('⚠️ No custom app_icon.png found to apply');
}

// 2. Ensure FileProvider file_paths.xml exists for Camera & File Uploads
const templateFilePaths = path.join(templateDir, 'file_paths.xml');
const xmlDir = path.join(androidResDir, 'xml');
if (!fs.existsSync(xmlDir)) {
  fs.mkdirSync(xmlDir, { recursive: true });
}
if (fs.existsSync(templateFilePaths)) {
  fs.copyFileSync(templateFilePaths, path.join(xmlDir, 'file_paths.xml'));
  console.log('✅ Applied res/xml/file_paths.xml for Camera & File Upload FileProvider');
}

// 3. Synchronize strings.xml safely (prevents XML crashes with special characters like &)
const valuesDir = path.join(androidResDir, 'values');
if (!fs.existsSync(valuesDir)) {
  fs.mkdirSync(valuesDir, { recursive: true });
}
const stringsXml = "<?xml version='1.0' encoding='utf-8'?>\n<resources>\n    <string name=\"app_name\">Red fox</string>\n    <string name=\"title_activity_main\">Red fox</string>\n    <string name=\"package_name\">com.mobile.studio.redfox</string>\n    <string name=\"custom_url_scheme\">com.mobile.studio.redfox</string>\n</resources>\n";
fs.writeFileSync(path.join(valuesDir, 'strings.xml'), stringsXml, 'utf8');
console.log('✅ Synchronized values/strings.xml');

// 4. Apply custom AndroidManifest.xml (with permissions, queries, app name, orientation)
const templateManifest = path.join(templateDir, 'AndroidManifest.xml');
if (fs.existsSync(templateManifest)) {
  const targetManifest = path.join(androidMainDir, 'AndroidManifest.xml');
  fs.copyFileSync(templateManifest, targetManifest);
  console.log('✅ Applied custom AndroidManifest.xml');
}

// 5. Apply custom MainActivity.java (File/Image Upload Chooser, Native Loudspeaker TTS, WebRTC Mic/Cam)
const templateMainActivity = path.join(templateDir, 'MainActivity.java');
if (fs.existsSync(templateMainActivity)) {
  const mainActivityContent = fs.readFileSync(templateMainActivity, 'utf8');
  const packageMatch = mainActivityContent.match(/package\s+([a-zA-Z0-9_.]+);/);
  if (packageMatch && packageMatch[1]) {
    const pkgPath = packageMatch[1].replace(/\./g, path.sep);
    const targetJavaDir = path.join(rootDir, 'android', 'app', 'src', 'main', 'java', pkgPath);
    if (!fs.existsSync(targetJavaDir)) {
      fs.mkdirSync(targetJavaDir, { recursive: true });
    }
    fs.writeFileSync(path.join(targetJavaDir, 'MainActivity.java'), mainActivityContent);
    console.log('✅ Applied custom MainActivity.java to: ' + targetJavaDir);
  }

  const javaBaseDir = path.join(rootDir, 'android', 'app', 'src', 'main', 'java');
  if (fs.existsSync(javaBaseDir)) {
    const findAndReplaceMainActivity = (dir) => {
      const entries = fs.readdirSync(dir, { withFileTypes: true });
      for (const entry of entries) {
        const fullPath = path.join(dir, entry.name);
        if (entry.isDirectory()) {
          findAndReplaceMainActivity(fullPath);
        } else if (entry.name === 'MainActivity.java') {
          fs.writeFileSync(fullPath, mainActivityContent);
        }
      }
    };
    findAndReplaceMainActivity(javaBaseDir);
  }
}

// 6. Ensure native WebView assets have the Speaker TTS Bridge, AudioContext unlock, and Gboard clipboard fix
const assetsPublicIndex = path.join(rootDir, 'android', 'app', 'src', 'main', 'assets', 'public', 'index.html');
if (fs.existsSync(assetsPublicIndex)) {
  let html = fs.readFileSync(assetsPublicIndex, 'utf8');
  const bridgeBlock = "<style id=\"apk-clipboard-fix\">input, textarea, [contenteditable=\"true\"] { -webkit-user-select: text !important; user-select: text !important; }</style>\n<script id=\"apk-native-bridge\">\n(function () {\n  if (window.__apkNativeBridgeInstalled) return;\n  window.__apkNativeBridgeInstalled = true;\n\n  // 1. Auto-unlock Web AudioContext on user gesture so AI audio / voice replies play immediately\n  var activeAudioContexts = [];\n  var OrigAudioCtx = window.AudioContext || window.webkitAudioContext;\n  if (OrigAudioCtx) {\n    var WrappedAudioCtx = function () {\n      var ctx = new OrigAudioCtx();\n      activeAudioContexts.push(ctx);\n      return ctx;\n    };\n    WrappedAudioCtx.prototype = OrigAudioCtx.prototype;\n    if (window.AudioContext) window.AudioContext = WrappedAudioCtx;\n    if (window.webkitAudioContext) window.webkitAudioContext = WrappedAudioCtx;\n  }\n\n  function unlockAudioAndSpeaker() {\n    for (var i = 0; i < activeAudioContexts.length; i++) {\n      try {\n        if (activeAudioContexts[i].state === 'suspended') {\n          activeAudioContexts[i].resume();\n        }\n      } catch (e) {}\n    }\n    if (window.AndroidTTS && typeof window.AndroidTTS.enableSpeaker === 'function') {\n      try { window.AndroidTTS.enableSpeaker(); } catch (e) {}\n    }\n  }\n\n  document.addEventListener('touchstart', unlockAudioAndSpeaker, { passive: true });\n  document.addEventListener('click', unlockAudioAndSpeaker, { passive: true });\n\n  // 2. Ensure Speaker stays routed to Loudspeaker whenever Voice Mode opens microphone\n  if (navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {\n    var origGetUserMedia = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);\n    navigator.mediaDevices.getUserMedia = function (constraints) {\n      if (window.AndroidTTS && typeof window.AndroidTTS.enableSpeaker === 'function') {\n        try { window.AndroidTTS.enableSpeaker(); } catch (e) {}\n      }\n      return origGetUserMedia(constraints).then(function (stream) {\n        setTimeout(function () {\n          if (window.AndroidTTS && typeof window.AndroidTTS.enableSpeaker === 'function') {\n            try { window.AndroidTTS.enableSpeaker(); } catch (e) {}\n          }\n        }, 350);\n        return stream;\n      });\n    };\n  }\n\n  // 3. Bridge window.speechSynthesis to Native Android TextToSpeech + Loudspeaker inside APK\n  if (window.AndroidTTS && typeof window.AndroidTTS.speak === 'function') {\n    var utterances = {};\n    var uttCounter = 0;\n\n    if (!window.SpeechSynthesisUtterance) {\n      window.SpeechSynthesisUtterance = function (text) {\n        this.text = text || '';\n        this.lang = navigator.language || 'en-US';\n        this.rate = 1;\n        this.pitch = 1;\n        this.volume = 1;\n        this.voice = null;\n        this.onstart = null;\n        this.onend = null;\n        this.onerror = null;\n      };\n    }\n\n    window.__apkTtsEvent = function (type, id) {\n      var u = utterances[id];\n      if (!u) return;\n      if (type === 'start' && typeof u.onstart === 'function') {\n        try { u.onstart({ type: 'start', utterance: u }); } catch (e) {}\n      } else if (type === 'end') {\n        if (typeof u.onend === 'function') {\n          try { u.onend({ type: 'end', utterance: u }); } catch (e) {}\n        }\n        delete utterances[id];\n      } else if (type === 'error') {\n        if (typeof u.onerror === 'function') {\n          try { u.onerror({ type: 'error', utterance: u }); } catch (e) {}\n        }\n        delete utterances[id];\n      }\n    };\n\n    var nativeSynth = {\n      pending: false,\n      paused: false,\n      get speaking() {\n        try { return !!window.AndroidTTS.isSpeaking(); } catch (e) { return false; }\n      },\n      getVoices: function () {\n        try {\n          var raw = window.AndroidTTS.getVoicesJson();\n          var parsed = JSON.parse(raw || '[]');\n          return parsed.map(function (v) {\n            return {\n              name: v.name || 'Android Voice',\n              lang: v.lang || 'en-US',\n              voiceURI: v.name || 'android-tts',\n              localService: true,\n              default: true\n            };\n          });\n        } catch (e) {\n          return [{ name: 'Android System Voice', lang: 'en-US', voiceURI: 'android-tts', localService: true, default: true }];\n        }\n      },\n      speak: function (utterance) {\n        if (!utterance || !utterance.text) return;\n        var id = 'utt_' + (++uttCounter);\n        utterances[id] = utterance;\n        var lang = utterance.lang || (utterance.voice && utterance.voice.lang) || '';\n        var rate = typeof utterance.rate === 'number' ? utterance.rate : 1.0;\n        var pitch = typeof utterance.pitch === 'number' ? utterance.pitch : 1.0;\n        window.AndroidTTS.speak(String(utterance.text), rate, pitch, String(lang), id);\n      },\n      cancel: function () {\n        utterances = {};\n        try { window.AndroidTTS.stop(); } catch (e) {}\n      },\n      pause: function () {\n        try { window.AndroidTTS.stop(); } catch (e) {}\n      },\n      resume: function () {},\n      addEventListener: function () {},\n      removeEventListener: function () {}\n    };\n\n    try {\n      Object.defineProperty(window, 'speechSynthesis', {\n        value: nativeSynth,\n        configurable: true\n      });\n    } catch (e) {\n      window.speechSynthesis = nativeSynth;\n    }\n  }\n})();\n</script>";
  if (!html.includes('id="apk-native-bridge"')) {
    if (html.includes('</head>')) {
      html = html.replace('</head>', bridgeBlock + '\n</head>');
    } else {
      html = bridgeBlock + '\n' + html;
    }
    fs.writeFileSync(assetsPublicIndex, html, 'utf8');
    console.log('✅ Injected Native Speaker TTS & Gboard Clipboard Bridge into WebView assets');
  }
}

console.log('✨ All Android icons, file upload handlers, loudspeaker TTS, and voice bridges applied!');

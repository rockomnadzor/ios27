"""Накладывает Semax на официальные исходники Telegram: python3 patch.py <папка с исходниками>."""
import pathlib
import shutil
import sys

root = pathlib.Path(sys.argv[1])
here = pathlib.Path(__file__).resolve().parent
PACKAGE = "com.rockomnadzor.semaxgram"
J = "TMessagesProj/src/main/java/org/telegram/"


def edit(path, old, new, count=1):
    file = root / path
    text = file.read_text(encoding="utf-8")
    found = text.count(old)
    if found != count:
        sys.exit(f"{path}: ожидалось {count} совпадений, найдено {found}: {old!r}")
    file.write_text(text.replace(old, new), encoding="utf-8")


shutil.copytree(here / "overlay", root, dirs_exist_ok=True)

# сборка: свой пакет, только arm64, без R8, Python
edit("gradle.properties", "APP_PACKAGE=org.telegram.messenger", "APP_PACKAGE=" + PACKAGE)
edit("build.gradle", "classpath 'com.android.tools.build:gradle:9.5.2'",
     "classpath 'com.android.tools.build:gradle:9.5.2'\n        classpath 'com.chaquo.python:gradle:17.2.0'")
app = "TMessagesProj_App/build.gradle"
edit(app, "apply plugin: 'org.telegram.build-app-plugin'",
     "apply plugin: 'org.telegram.build-app-plugin'\napply plugin: 'com.chaquo.python'\n\n"
     "chaquopy {\n    defaultConfig {\n        version = '3.11'\n    }\n}")
edit(app, "minSdk 23", "minSdk 24")
edit(app, 'abiFilters "armeabi-v7a", "arm64-v8a", "x86", "x86_64"', 'abiFilters "arm64-v8a"', 2)
text = (root / app).read_text()
start = text.index("        release {\n            debuggable false")
end = text.index("        }\n", start)
block = text[start:end].replace("minifyEnabled true", "minifyEnabled false").replace(
    "shrinkResources true", "shrinkResources false")
(root / app).write_text(text[:start] + block + text[end:])
edit("TMessagesProj/build.gradle", "        minSdk 23\n",
     "        minSdk 23\n        ndk {\n            abiFilters 'arm64-v8a'\n        }\n")
services = root / "TMessagesProj_App/google-services.json"
services.write_text(services.read_text().replace('"org.telegram.messenger"', f'"{PACKAGE}"'))

# имя и значок: это не официальный Telegram
edit("TMessagesProj/src/main/res/values/strings.xml",
     '<string name="AppName">Telegram</string>', '<string name="AppName">Semax Gram</string>')
release = "TMessagesProj/config/release/AndroidManifest_SDK23.xml"
edit(release, 'android:icon="@mipmap/ic_launcher"', 'android:icon="@drawable/semax_icon"')
edit(release, 'android:roundIcon="@mipmap/ic_launcher_round"', 'android:roundIcon="@drawable/semax_icon"')
manifest = "TMessagesProj/src/main/AndroidManifest.xml"
edit(manifest, """        <activity-alias
            android:enabled="true"
            android:name="org.telegram.messenger.DefaultIcon"
            android:targetActivity="org.telegram.ui.LaunchActivity\"""",
     """        <activity
            android:name="org.telegram.semax.SemaxKeysActivity"
            android:exported="false"
            android:theme="@android:style/Theme.DeviceDefault.NoActionBar" />
        <activity
            android:name="org.telegram.semax.SemaxSettingsActivity"
            android:exported="false"
            android:theme="@android:style/Theme.DeviceDefault.NoActionBar" />

        <activity-alias
            android:enabled="true"
            android:name="org.telegram.messenger.DefaultIcon"
            android:targetActivity="org.telegram.semax.SemaxKeysActivity\"""")

# ключи API вводятся в приложении
build_vars = J + "messenger/BuildVars.java"
edit(build_vars, "public static int APP_ID = 4;", "public static int APP_ID = 0;")
edit(build_vars, 'public static String APP_HASH = "014b35b6184100b085b0d0572f9b5103";',
     'public static String APP_HASH = "";')
for name in ("SUPPORTS_PASSKEYS", "SUPPORTS_FPNV", "CHECK_UPDATES"):
    edit(build_vars, f"public static boolean {name} = true;", f"public static boolean {name} = false;")

edit(J + "messenger/ApplicationLoader.java",
     "// AndroidUtilities must be initialized before FileLog",
     "org.telegram.semax.Semax.init(applicationContext);\n\n        // AndroidUtilities must be initialized before FileLog")

# все запросы к серверу проходят здесь
edit(J + "tgnet/ConnectionsManager.java",
     """            FileLog.d("send request " + object + " with token = " + requestToken);
        }
        try {""",
     """            FileLog.d("send request " + object + " with token = " + requestToken);
        }
        if (!org.telegram.semax.Semax.allow(object)) {
            return;
        }
        try {""")
edit(J + "messenger/SendMessagesHelper.java",
     "public void sendMessage(SendMessageParams sendMessageParams) {",
     "public void sendMessage(SendMessageParams sendMessageParams) {\n"
     "        if (!org.telegram.semax.Semax.onSend(sendMessageParams)) {\n            return;\n        }")

controller = J + "messenger/MessagesController.java"
text = (root / controller).read_text()
start = text.index("public boolean updateInterfaceWithMessages(long dialogId, ArrayList<MessageObject> messages, int mode) {")
brace = text.index("{", start) + 1
text = text[:brace] + """
        if (mode == 0 && messages != null) {
            for (MessageObject semax : messages) {
                if (semax != null && semax.messageOwner != null) {
                    org.telegram.semax.Semax.onMessage(currentAccount, dialogId, semax.messageOwner.message, semax.isOut());
                }
            }
        }""" + text[brace:]
(root / controller).write_text(text)

# пункт в настройках
settings = J + "ui/SettingsActivity.java"
anchor = "        items.add(SettingCell.Factory.of(1, IconBackgroundColors.BLUE.top"
edit(settings, anchor,
     "        items.add(SettingCell.Factory.of(940, IconBackgroundColors.PURPLE.top, IconBackgroundColors.PURPLE.bottom, "
     'R.drawable.settings_features, "Semax", "Нечиталка и плагины"));\n' + anchor)
edit(settings, """        switch (item.id) {
            case 1:""", """        switch (item.id) {
            case 940:
                getParentActivity().startActivity(new android.content.Intent(getParentActivity(),
                        org.telegram.semax.SemaxSettingsActivity.class));
                break;
            case 1:""")
print("Semax наложен")

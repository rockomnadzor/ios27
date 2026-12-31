package org.telegram.semax;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SendMessagesHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Всё, что мод добавляет к клиенту: ключи API, нечиталка и точки входа для плагинов. */
public final class Semax {
    public static final String GHOST_READ = "ghost_read";
    public static final String GHOST_STORIES = "ghost_stories";
    public static final String GHOST_TYPING = "ghost_typing";
    public static final String GHOST_ONLINE = "ghost_online";

    /** Движок плагинов живёт в модуле приложения: только там подключён Python. */
    public interface Engine {
        /** Каждая строка: файл, название, описание, ошибка. */
        List<String[]> reload(String folder, String[] disabled);

        /** null — отправку отменить. */
        String onSend(long dialogId, String text);

        /** false — запрос не отправлять. */
        boolean onRequest(String name, Object request);

        void onMessage(int account, long dialogId, String text, boolean out);
    }

    private static final Set<String> READS = new HashSet<>(Arrays.asList(
            "messages_readHistory", "channels_readHistory", "messages_readEncryptedHistory",
            "messages_readDiscussion", "messages_readSavedHistory", "messages_readMessageContents",
            "channels_readMessageContents", "messages_readMentions", "messages_readReactions",
            "messages_readPollVotes"));

    private static Context context;
    private static SharedPreferences prefs;
    private static volatile Engine engine;
    private static volatile List<String[]> plugins = new ArrayList<>();

    private Semax() {
    }

    public static void init(Context application) {
        context = application;
        prefs = application.getSharedPreferences("semax", Context.MODE_PRIVATE);
        BuildVars.APP_ID = prefs.getInt("api_id", 0);
        BuildVars.APP_HASH = prefs.getString("api_hash", "");
        if (hasKeys()) {
            reloadPlugins();
        }
    }

    public static SharedPreferences prefs() {
        return prefs;
    }

    public static boolean hasKeys() {
        return prefs != null && prefs.getInt("api_id", 0) > 0 && !prefs.getString("api_hash", "").isEmpty();
    }

    public static boolean flag(String key) {
        return prefs != null && prefs.getBoolean(key, GHOST_READ.equals(key));
    }

    public static int blocked() {
        return prefs.getInt("blocked", 0);
    }

    public static File folder() {
        File folder = new File(context.getFilesDir(), "semax_plugins");
        folder.mkdirs();
        return folder;
    }

    public static List<String[]> plugins() {
        return plugins;
    }

    public static synchronized void reloadPlugins() {
        try {
            String[] files = folder().list();
            // без плагинов Python не запускаем: он заметно замедляет старт
            if (engine == null && (files == null || files.length == 0)) {
                plugins = new ArrayList<>();
                return;
            }
            if (engine == null) {
                engine = (Engine) Class.forName("org.telegram.messenger.SemaxPython")
                        .getConstructor(Context.class).newInstance(context);
            }
            Set<String> off = prefs.getStringSet("disabled", new HashSet<>());
            plugins = engine.reload(folder().getAbsolutePath(), off.toArray(new String[0]));
        } catch (Throwable e) {
            FileLog.e(e);
            List<String[]> failed = new ArrayList<>();
            failed.add(new String[]{"", "Движок плагинов не запустился", "", String.valueOf(e)});
            plugins = failed;
        }
    }

    /** Вызывается перед каждым запросом к серверу. false — не отправлять. */
    public static boolean allow(Object request) {
        if (prefs == null || request == null) {
            return true;
        }
        try {
            String type = request.getClass().getSimpleName();
            int at = type.indexOf('_');
            String name = at < 0 ? type : type.substring(at + 1);
            boolean hide = READS.contains(name) && flag(GHOST_READ)
                    || (name.equals("stories_readStories") || name.equals("stories_incrementStoryViews")) && flag(GHOST_STORIES)
                    || (name.equals("messages_setTyping") || name.equals("messages_setEncryptedTyping")) && flag(GHOST_TYPING);
            if (hide) {
                prefs.edit().putInt("blocked", blocked() + 1).apply();
                return false;
            }
            if (name.equals("account_updateStatus") && flag(GHOST_ONLINE)) {
                request.getClass().getField("offline").setBoolean(request, true);
            }
            Engine current = engine;
            return current == null || current.onRequest(name, request);
        } catch (Throwable e) {
            FileLog.e(e);
            return true;
        }
    }

    /** false — плагин отменил отправку. */
    public static boolean onSend(SendMessagesHelper.SendMessageParams params) {
        Engine current = engine;
        if (current == null || params == null || params.message == null) {
            return true;
        }
        try {
            String text = current.onSend(params.peer, params.message);
            if (text == null) {
                return false;
            }
            if (!text.equals(params.message)) {
                params.message = text;
                // разметка считалась по старому тексту
                params.entities = null;
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return true;
    }

    public static void onMessage(int account, long dialogId, String text, boolean out) {
        Engine current = engine;
        if (current == null || text == null) {
            return;
        }
        try {
            current.onMessage(account, dialogId, text, out);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }
}

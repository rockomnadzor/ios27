package org.telegram.messenger;

import android.content.Context;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.telegram.semax.Semax;

import java.util.ArrayList;
import java.util.List;

/** Мост к Python: сам движок плагинов написан в semax.py. */
public class SemaxPython implements Semax.Engine {
    private final PyObject module;
    private volatile boolean requests;

    public SemaxPython(Context context) {
        if (!Python.isStarted()) {
            Python.start(new AndroidPlatform(context));
        }
        module = Python.getInstance().getModule("semax");
    }

    @Override
    public List<String[]> reload(String folder, String[] disabled) {
        List<String[]> result = new ArrayList<>();
        for (PyObject row : module.callAttr("load", folder, disabled).asList()) {
            result.add(row.toString().split("\u0001", -1));
        }
        requests = module.callAttr("wants", "on_request").toBoolean();
        return result;
    }

    @Override
    public String onSend(long dialogId, String text) {
        PyObject result = module.callAttr("on_send", dialogId, text);
        return result == null ? null : result.toString();
    }

    @Override
    public boolean onRequest(String name, Object request) {
        return !requests || module.callAttr("on_request", name, request).toBoolean();
    }

    @Override
    public void onMessage(int account, long dialogId, String text, boolean out) {
        module.callAttr("on_message", account, dialogId, text, out);
    }

    /** Для плагинов: отправить сообщение от имени аккаунта. */
    public static void send(int account, long dialogId, String text) {
        AndroidUtilities.runOnUIThread(() -> SendMessagesHelper.getInstance(account)
                .sendMessage(SendMessagesHelper.SendMessageParams.of(text, dialogId)));
    }

    public static void toast(String text) {
        AndroidUtilities.runOnUIThread(() -> android.widget.Toast
                .makeText(ApplicationLoader.applicationContext, text, android.widget.Toast.LENGTH_SHORT).show());
    }

    public static int selectedAccount() {
        return UserConfig.selectedAccount;
    }
}

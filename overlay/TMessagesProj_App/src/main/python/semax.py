"""Движок плагинов Semax.

Плагин — обычный .py-файл. Все функции необязательны:

    NAME = "Название"
    DESCRIPTION = "Что делает"

    def on_load(api): ...
    def on_send(api, dialog_id, text):       # строка — заменить, False — не отправлять, None — как есть
    def on_message(api, dialog_id, text, out): ...
    def on_request(api, name, request):      # False — не отправлять запрос на сервер
"""
import os
import threading
import traceback
import types

from java import jclass

Bridge = jclass("org.telegram.messenger.SemaxPython")

_plugins = []
_context = threading.local()


class Api:
    def __init__(self, name):
        self.name = name

    def toast(self, text):
        Bridge.toast(str(text))

    def log(self, text):
        print(f"[{self.name}] {text}")

    def send(self, dialog_id, text):
        """Отправить сообщение; в on_message — тем же аккаунтом, что получил."""
        account = getattr(_context, "account", None)
        if account is None:
            account = Bridge.selectedAccount()
        Bridge.send(account, int(dialog_id), str(text))


def _error(plugin):
    plugin["error"] = traceback.format_exc(limit=3).strip().splitlines()[-1]
    traceback.print_exc()


def load(folder, disabled):
    off = set(disabled)
    loaded, rows = [], []
    for file in sorted(os.listdir(folder)):
        if not file.endswith(".py"):
            continue
        plugin = {"file": file, "name": file[:-3], "about": "", "error": "", "module": None}
        if file not in off:
            try:
                module = types.ModuleType("semax_" + file[:-3])
                with open(os.path.join(folder, file), encoding="utf-8") as source:
                    exec(compile(source.read(), file, "exec"), module.__dict__)
                plugin["module"] = module
                plugin["name"] = str(getattr(module, "NAME", plugin["name"]))
                plugin["about"] = str(getattr(module, "DESCRIPTION", ""))
                plugin["api"] = Api(plugin["name"])
                if hasattr(module, "on_load"):
                    module.on_load(plugin["api"])
                loaded.append(plugin)
            except Exception:
                plugin["module"] = None
                _error(plugin)
        rows.append("\u0001".join((plugin["file"], plugin["name"], plugin["about"], plugin["error"])))
    _plugins[:] = loaded
    return rows


def _hooks(name):
    for plugin in list(_plugins):
        hook = getattr(plugin["module"], name, None)
        if hook is not None:
            yield plugin, hook


def wants(name):
    return any(True for _ in _hooks(name))


def on_send(dialog_id, text):
    for plugin, hook in _hooks("on_send"):
        try:
            result = hook(plugin["api"], dialog_id, text)
            if result is False:
                return None
            if isinstance(result, str):
                text = result
        except Exception:
            _error(plugin)
    return text


def on_message(account, dialog_id, text, out):
    _context.account = account
    try:
        for plugin, hook in _hooks("on_message"):
            try:
                hook(plugin["api"], dialog_id, text, out)
            except Exception:
                _error(plugin)
    finally:
        _context.account = None


def on_request(name, request):
    for plugin, hook in _hooks("on_request"):
        try:
            if hook(plugin["api"], name, request) is False:
                return False
        except Exception:
            _error(plugin)
    return True

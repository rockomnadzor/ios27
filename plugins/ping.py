NAME = "Пинг"
DESCRIPTION = "Напиши .ping в любом чате — сообщение заменится на «понг»"


def on_send(api, dialog_id, text):
    if text.strip() == ".ping":
        return "понг 🏓"

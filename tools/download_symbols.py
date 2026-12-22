"""Refresh official Material Symbols from Google Fonts (see LICENSE-material-symbols).

Stored as vector XML because Compose resources can't render SVG on Android.
"""

import re
from pathlib import Path
from urllib.request import urlopen


NAMES = (
    "account_balance", "account_balance_wallet", "credit_card", "arrow_downward", "add", "arrow_back", "backspace", "calendar_today", "check", "check_circle", "clear", "delete",
    "drag_indicator", "expand_more", "file_download", "help", "home", "keyboard_arrow_right", "list", "lock", "lock_open",
    "north_east", "notifications", "open_in_new", "battery_android_full", "pending_actions", "pie_chart", "receipt_long",
    "schedule", "search", "settings", "south_west", "swap_horiz", "visibility", "visibility_off",
    "event_upcoming", "chevron_left", "chevron_right", "menu", "menu_open",
    "handshake", "link", "link_off", "more_vert",
    "date_range", "payments", "close", "select_all", "deselect", "history", "star", "info",
    "savings", "celebration", "remove", "edit", "pause", "play_arrow", "bar_chart", "insert_chart",
    "auto_awesome", "checklist", "sticky_note_2", "push_pin", "label", "image", "sell",
)
FILLED_NAMES = ("home", "pie_chart", "receipt_long", "event_upcoming", "handshake", "star", "bar_chart", "insert_chart", "push_pin")
# Home-screen widgets and launcher shortcuts load Android resources only.
ANDROID_NAMES = (("radio_button_unchecked", False), ("check_circle", True), ("add", False), ("receipt_long", False))


def write(target, name, filled):
    variant = "fill1" if filled else "default"
    url = f"https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsoutlined/{name}/{variant}/24px.svg"
    path = re.search(r'<path d="([^"]+)"', urlopen(url).read().decode()).group(1)
    # Compose cannot resolve Android color resources. Fill is only a mask; Icon() tints it from the theme.
    suffix = "_filled" if filled else ""
    target.mkdir(parents=True, exist_ok=True)
    (target / f"symbol_{name}{suffix}.xml").write_text(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp"\n'
        '    android:viewportWidth="960" android:viewportHeight="960">\n'
        f'    <group android:translateY="960"><path android:fillColor="#FF000000" android:pathData="{path}"/></group>\n'
        '</vector>\n', newline="\n")


for name, filled in [(name, False) for name in NAMES] + [(name, True) for name in FILLED_NAMES]:
    write(Path("shared/src/commonMain/composeResources/drawable"), name, filled)
for name, filled in ANDROID_NAMES:
    write(Path("app/src/main/res/drawable"), name, filled)

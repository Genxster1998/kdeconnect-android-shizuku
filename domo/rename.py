#!/usr/bin/env python3
"""Calls the app Domo wherever a text means the app itself, in all languages.

    python3 domo/rename.py

"KDE Connect" stays where a text means the protocol or the other devices. After
merging from KDE Connect, take its version of the texts and run this again.
"""
# SPDX-FileCopyrightText: 2026 Genxster1998 <https://github.com/Genxster1998>
# SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
import pathlib
import re

NAMES = ["kde_connect", "no_permissions_remotekeyboard_ime", "mpris_notification_settings_summary",
         "sftp_manage_storage_permission_explanation", "pref_plugin_telepathy_mms_desc", "settings_export_logs",
         "remote_keyboard_service", "bluetooth_permission_needed_desc", "location_permission_needed_desc"]
TEXT = re.compile(r'(<string name="(?:%s)"[^>]*>)(.*?)(</string>)' % "|".join(NAMES), re.DOTALL)

here = pathlib.Path(__file__).resolve().parent.parent
for file in sorted(here.glob("src/*/res/values*/strings.xml")):
    old = file.read_text(encoding="utf-8")
    new = TEXT.sub(lambda found: found[1] + ("Domo" if 'name="kde_connect"' in found[1] and "main" in str(file.relative_to(here))
                                             else re.sub(r"(?i)KDE[ \u00a0-]?Connect", "Domo", found[2])) + found[3], old)
    if new != old:
        file.write_text(new, encoding="utf-8")
        print(file.relative_to(here))

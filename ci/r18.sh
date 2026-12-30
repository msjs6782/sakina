# Round 18: the day's page. Its lines follow what is recorded (prayers, adhkar, the khatma), the ticks by hand, the
# choices, the card on Home, the widget, and the Ramadan plan two months ahead. Sourced by ci/screenshots.sh (uses its
# helpers and phase8.sh's). Defines r18().

tools_json18() { adb shell run-as "$PKG" cat files/datastore/tools.json 2>/dev/null | tr -d '\r'; }
quran_json18() { adb shell run-as "$PKG" cat files/datastore/quran.json 2>/dev/null | tr -d '\r'; }

r18() {
save_log
adb shell svc power stayon true >/dev/null 2>&1
# 31 December 2026 at 15:30 in Riyadh: after Asr, 39 days before Ramadan 1448.
local ASR=2026-12-31T12:30:00Z NIGHT=2026-12-31T17:30:00Z RAMADAN=2027-02-15T15:30:00Z
local B=(--ez demo_reset true --ez demo_onboarded true --es demo_cities riyadh --es demo_active riyadh "${FREEZE[@]}")

# ---- The page under way: the next prayer to mark, what is recorded, a khatma half read, the week.
adb logcat -c
shot 950_day_sample 8 "${B[@]}" --es demo_now "$ASR" --es demo_my_day sample --es demo_route my_day
ui_has id my_day_next && check day_page PASS "opens with what comes next" || check day_page FAIL "no next deed" critical
adb shell input swipe 540 1800 540 700 500; sleep 1; cap 951_day_sample_lower
ui_has id ramadan_prep && check day_ramadan_prep PASS "the Ramadan card shows 39 days ahead" || check day_ramadan_prep FAIL "no Ramadan card"
# A khatma for Ramadan asks before replacing the one in progress.
tap_scroll id ramadan_khatma_make && sleep 1 && cap 952_ramadan_khatma_ask
tap exact "استبدلها" && sleep 1.5
quran_json18 | grep -q '"days":30\|"days":29' && ui_has id ramadan_khatma_set && check day_ramadan_khatma PASS "planned for the month" || check day_ramadan_khatma FAIL "$(quran_json18 | grep -o '"khatma":{[^}]*}')"
cap 953_ramadan_khatma_set

# ---- Marking from the big button, and a tick by hand.
start "${B[@]}" --es demo_now "$ASR" --es demo_my_day sample --es demo_route my_day; sleep 8
tap id my_day_act; sleep 2; cap 954_day_after_asr
tools_json18 | grep -q '"prayed":{"2026-12-31":7}' && check day_mark_prayer PASS "Asr marked in the prayer log" || check day_mark_prayer FAIL "$(tools_json18 | grep -o '"prayed":{[^}]*}')"
tap_scroll id day_tick_own1 && sleep 2
tools_json18 | grep -q '"ticks":{"2026-12-31":\["own1"\]}' && check day_tick PASS "own line ticked" || check day_tick FAIL "$(tools_json18 | grep -o '"ticks":{[^}]*}')"
tools_json18 | grep -q '"2026-12-31":[1-9][0-9]*[,}]' && check day_log PASS "the day's percent is noted" || check day_log FAIL "$(tools_json18 | grep -o '"days":{[^}]*}')"

# ---- What is on the page.
start "${B[@]}" --es demo_now "$ASR" --es demo_my_day sample --es demo_route my_day; sleep 7
tap id my_day_edit; sleep 1.5; cap 955_day_edit
tap_scroll id day_on_witr; sleep 1; cap 956_day_edit_witr
tools_json18 | grep -q '"on":\[[^]]*"witr"' && check day_choices PASS "Witr added" || check day_choices FAIL "$(tools_json18 | grep -o '"on":\[[^]]*\]')"

# ---- All done, at night; empty; dark, English and the other looks; large text.
shot 957_day_full 8 "${B[@]}" --es demo_now "$NIGHT" --es demo_my_day full --es demo_route my_day
ui_has id my_day_done && check day_full PASS "complete" || check day_full FAIL "not shown as complete"
shot 958_day_empty 7 "${B[@]}" --es demo_now "$ASR" --es demo_my_day empty --es demo_route my_day
shot 959_day_dark 7 "${B[@]}" --es demo_now "$NIGHT" --es demo_my_day sample --es demo_route my_day --es demo_theme DARK
shot 960_day_english 7 "${B[@]}" --es demo_now "$ASR" --es demo_my_day sample --es demo_route my_day --es demo_lang en
shot 961_day_raml 7 "${B[@]}" --es demo_now "$ASR" --es demo_my_day sample --es demo_route my_day --es demo_style RAML
adb shell settings put system font_scale 1.3
shot 962_day_large_text 8 "${B[@]}" --es demo_now "$ASR" --es demo_my_day sample --es demo_route my_day
adb shell settings put system font_scale 1.0

# ---- In Ramadan the fast and taraweeh join the page.
shot 963_day_ramadan 8 "${B[@]}" --es demo_now "$RAMADAN" --es demo_my_day sample --es demo_route my_day
scroll_to id day_line_taraweeh 6 && check day_in_ramadan PASS "fast and taraweeh on the page" || check day_in_ramadan FAIL "taraweeh missing"
cap 964_day_ramadan_lines

# ---- Home: the card under quick access.
start "${B[@]}" --es demo_now "$ASR" --es demo_my_day sample; sleep 8
scroll_to id home_my_day 8 && check day_home_card PASS "on Home" || check day_home_card FAIL "not found"
into_view home_my_day; cap 965_home_card
tap id home_my_day; sleep 1.5
ui_has id my_day_next && check day_home_opens PASS "opens the page" || check day_home_opens FAIL "page not opened"

# ---- The widget: in the gallery on a colour and on the scene, and at its sizes.
start "${B[@]}" --es demo_now "$ASR" --es demo_my_day sample --es demo_route widgets --ez demo_widget_sizes true; sleep 9
scroll_to id gallery_myday 45; into_view gallery_myday; cap 966_widget_myday
adb shell input swipe 540 1600 540 1000 500; sleep 1; cap 967_widget_myday_sizes
start "${B[@]}" --es demo_now "$NIGHT" --es demo_my_day full --es demo_route widgets --es demo_gallery_bg SCENE; sleep 8
scroll_to id gallery_myday 45; into_view gallery_myday; cap 968_widget_myday_full
wlog | grep -qE "preview failed|render failed" && check widget_myday FAIL "$(wlog | grep failed | head -2 | tr '\n' ' ')" || check widget_myday PASS "drawn"
save_log
}

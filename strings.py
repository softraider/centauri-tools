#!/usr/bin/env python3
"""Interface texts: key | English | Українська. Run to regenerate both strings.xml files."""
T = r"""
app_name|Centauri Tools|Centauri Tools
tab_printer|Printer|Принтер
tab_control|Control|Керування
tab_files|Files|Файли
tab_filament|Filament|Філамент
tab_history|History|Історія
settings|Settings|Налаштування
back|Back|Назад
save|Save|Зберегти
set|Set|Встановити
off|Off|Вимк.
edit|Edit|Змінити
delete|Delete|Видалити
search|Search|Пошук
refresh|Refresh|Оновити
run|Run|Виконати
less|Show less|Згорнути
show_all|Show all|Показати всі
now|now|зараз
min_ago|%1$d min ago|%1$d хв тому
unit_mm|mm|мм
unit_m|m|м
unit_g|g|г
d_less_min|< 1 min|< 1 хв
d_min|%1$d min|%1$d хв
d_hm|%1$d h %2$d min|%1$d год %2$d хв
left|%1$s left|лишилось %1$s
st_offline|No connection|Немає зв’язку
st_connecting|Connecting…|З’єднання…
st_klippy|Klipper is not ready|Klipper не готовий
st_printing|Printing|Друкує
st_paused|Paused|На паузі
st_complete|Print finished|Друк завершено
st_cancelled|Print cancelled|Друк скасовано
st_error|Print error|Помилка друку
st_busy|Busy|Виконує команду
st_idle|Ready|Готовий
no_link|No connection to %1$s|Немає зв’язку з %1$s
no_link_text|Check that the printer is on and the phone is on the same network. The app keeps trying.|Перевірте, чи увімкнено принтер і чи телефон у тій самій мережі. Застосунок пробує під’єднатися далі.
need_connection|Available when the printer is connected|Доступно, коли принтер на зв’язку
loading|Loading…|Завантаження…
load_failed|Could not load|Не вдалося завантажити
restart|Restart Klipper|Перезапустити Klipper
fw_restart|Restart firmware|Перезапустити прошивку
camera|Camera|Камера
cam_wait|Connecting to the camera…|Під’єднання до камери…
cam_fail|Camera is not responding|Камера не відповідає
layer|Layer|Шар
printed_time|Elapsed|Минуло
remaining|Left|Лишилось
finish|Finish|Кінець
estimate|Estimate|Оцінка
by_slicer|Slicer|Слайсер
total_time|Total|Всього
unit_mms|mm/s|мм/с
unit_mm3s|mm³/s|мм³/с
pause|Pause|Пауза
resume|Resume|Продовжити
pause_q|Pause the print?|Поставити друк на паузу?
cancel_print|Cancel|Скасувати
cancel_q|Cancel the print?|Скасувати друк?
cancel_text|The print cannot be continued afterwards.|Продовжити цей друк потім не вийде.
exclude_object|Skip an object|Пропустити об’єкт
exclude_q|Stop printing this object?|Не друкувати далі цей об’єкт?
exclude|Skip|Пропустити
excluded|skipped|пропущено
now_printing|printing now|друкується
temperatures|Temperatures|Температури
nozzle|Nozzle|Сопло
bed|Bed|Стіл
chamber|Chamber|Камера друку
more_sensors|More sensors|Інші датчики
chart_desc|Nozzle and bed temperature over the last 15 minutes|Температура сопла і стола за останні 15 хвилин
tuning|Tuning|Підлаштування
speed|Speed|Швидкість
flow|Flow|Потік
z_offset|Z offset, mm|Зсув Z, мм
fans|Fans|Вентилятори
fan_part|Part cooling|Обдув деталі
fan_aux|Auxiliary fan|Додатковий обдув
fan_case|Exhaust fan|Витяжка
led_case|Chamber light|Світло в камері
led_hotend|Nozzle light|Світло біля сопла
locked_printing|Movement and heating are locked while printing.|Під час друку рух і нагрів заблоковано.
locked_busy|The printer is running a command.|Принтер виконує команду.
movement|Movement|Рух
home_xy|Home X and Y|Паркування X і Y
home_all|Home all axes|Паркувати всі осі
home_q|Home all axes?|Паркувати всі осі?
home_text|Z is homed with the nozzle over the bed, so a part left on the plate would be hit.|Вісь Z паркується із соплом над столом, тож воно зачепить деталь, якщо вона лишилась на пластині.
plate_clear|The plate is empty|Пластина порожня
motors_off|Motors off|Вимкнути мотори
bed_up|Bed up|Стіл угору
bed_down|Bed down|Стіл униз
preheat|Preheat|Попередній нагрів
heat|Heat|Нагріти
cool_down|Turn off heating|Вимкнути нагрів
extruder|Extruder|Екструдер
extrude|Extrude|Видавити
retract|Retract|Втягнути
nozzle_cold|The nozzle must be at 180° or hotter.|Сопло має бути нагріте щонайменше до 180°.
macros|Macros|Макроси
macros_hint|Star the macros you use often and they will appear here.|Позначте зірочкою потрібні макроси, і вони з’являться тут.
macro_args|Parameters (optional)|Параметри (необов’язково)
star|Favourite|Обране
console|Console|Консоль
upload|Upload G-code|Завантажити G-code на принтер
uploaded|Uploaded: %1$s|Завантажено: %1$s
upload_failed|Upload failed: %1$s|Не вдалося завантажити: %1$s
not_gcode|Not a .gcode file: %1$s|Це не файл .gcode: %1$s
no_files|No files here|Тут немає файлів
print|Print|Друкувати
printer_busy|The printer is busy.|Принтер зайнятий.
delete_q|Delete the file from the printer?|Видалити файл із принтера?
stock_title|Sliced for the stock Elegoo firmware|Файл для заводської прошивки Elegoo
stock_text|It contains %1$s, which triggers an emergency stop on COSMOS. Slice it again with the COSMOS profile.|У ньому є команда %1$s, через яку COSMOS зробить аварійну зупинку. Наріжте модель заново з профілем COSMOS.
check_failed|Could not check the file for stock firmware commands|Не вдалося перевірити файл на команди заводської прошивки
lane_empty|No filament in CANVAS for: %1$s|У CANVAS немає філаменту для: %1$s
canvas|CANVAS|CANVAS
spools|Spools|Котушки
no_spools|No spools in Spoolman|У Spoolman немає котушок
no_spoolman|Set the Spoolman address in the printer settings.|Вкажіть адресу Spoolman у налаштуваннях принтера.
spool_for|Spool for %1$s|Котушка для %1$s
assign_spool|Spool|Котушка
remaining_for|Filament left: %1$s|Залишок: %1$s
empty|Empty|Порожньо
unknown_filament|Filament not specified|Філамент не вказано
in_nozzle|in nozzle|у соплі
load|Load|Подати
unload|Remove|Вийняти
load_q|Load %1$s into the nozzle?|Подати %1$s у сопло?
load_text|The nozzle will heat to %1$d° and the current filament will be replaced.|Сопло нагріється до %1$d°, поточний філамент буде замінено.
unload_q|Remove filament from %1$s?|Вийняти філамент із %1$s?
unload_text|The nozzle will heat to %1$d°, then the filament will be cut and wound back out of the CANVAS.|Сопло нагріється до %1$d°, далі філамент буде відрізано й витягнуто з CANVAS.
eject_text|The filament will be wound back out of the CANVAS.|Філамент буде витягнуто з CANVAS.
will_home|The axes are not homed: the printer will home first, with the nozzle going down over the middle of the bed.|Осі не запарковано: принтер спершу паркуватиме їх, і сопло опуститься над серединою стола.
totals|Total|Загалом
t_jobs|Prints|Друків
t_time|Time|Час
t_filament|Filament|Філамент
h_completed|Finished|Завершено
h_cancelled|Cancelled|Скасовано
h_error|Interrupted|Перервано
estop|Emergency stop|Аварійна зупинка
estop_q|Stop the printer immediately?|Негайно зупинити принтер?
estop_text|Motors and heaters switch off at once and the current print is lost. Klipper will need a restart.|Мотори й нагрів одразу вимкнуться, поточний друк буде втрачено. Klipper доведеться перезапустити.
printers|Printers|Принтери
add_printer|Add printer|Додати принтер
p_name|Name|Назва
p_host|Printer address|Адреса принтера
p_spoolman|Spoolman address|Адреса Spoolman
p_spoolman_hint|Leave empty to take it from the printer|Якщо порожньо, візьметься з принтера
p_key|Moonraker API key (if used)|Ключ API Moonraker (якщо є)
connect|Connect|Під’єднатися
welcome|Connect your printer|Під’єднайте принтер
welcome_text|Enter the address you use to open Mainsail. The phone must be on the same network.|Введіть адресу, за якою відкривається Mainsail. Телефон має бути в тій самій мережі.
monitoring|Background notifications|Сповіщення у фоні
mon_off|Off|Вимкнено
mon_printing|While printing|Під час друку
mon_always|Always|Завжди
mon_hint|“While printing” works if the app was opened at least once during the print. “Always” also catches prints started from the computer, but uses more battery.|«Під час друку» працює, якщо застосунок хоч раз відкрили після початку друку. «Завжди» помічає і друк, запущений з комп’ютера, але витрачає більше заряду.
language|Language|Мова
as_system|Same as phone|Як у телефоні
lang_uk|Українська|Українська
lang_en|English|English
theme|Theme|Тема
theme_dark|Dark|Темна
theme_light|Light|Світла
ch_progress|Print progress|Хід друку
ch_alert|Print events|Події друку
al_done|Print finished|Друк завершено
al_paused|Print paused|Друк на паузі
al_error|Print error|Помилка друку
al_cancelled|Print cancelled|Друк скасовано
al_afc|CANVAS error|Помилка CANVAS
al_shutdown|Klipper stopped during the print|Klipper зупинився під час друку
al_lost|Lost connection to the printer|Втрачено зв’язок із принтером
tab_orca|Orca|Orca
updates|Updates|Оновлення
up_auto|Update automatically|Оновлювати автоматично
up_hint|New versions come from the project’s GitHub page. They are installed when the app is closed, never during a print. Before Android 12 you confirm each one.|Нові версії беруться зі сторінки проєкту на GitHub. Встановлюються, коли застосунок згорнуто, і ніколи під час друку. До Android 12 кожне оновлення треба підтвердити.
up_available|Version %1$s is available|Доступна версія %1$s
up_now|Update|Оновити
up_check|Check|Перевірити
up_version|Version %1$s|Версія %1$s
up_latest|Version %1$s is the latest|Версія %1$s — найновіша
up_failed|Update failed: %1$s|Не вдалося оновити: %1$s
p_orca|OrcaSlicer address|Адреса OrcaSlicer
p_orca_hint|Needs the OrcaSlicer MCP build with Remote API on. Empty: no Orca tab.|Потрібна збірка OrcaSlicer MCP з увімкненим Remote API. Якщо порожньо, вкладки Orca не буде.
p_orca_key|OrcaSlicer token|Токен OrcaSlicer
p_orca_key_hint|OrcaSlicer: Preferences, Remote API|В OrcaSlicer: Preferences, Remote API
o_offline|OrcaSlicer is not answering|OrcaSlicer не відповідає
o_token|OrcaSlicer refused the token. Check it in the printer settings.|OrcaSlicer не прийняв токен. Перевірте його в налаштуваннях принтера.
o_untitled|Untitled project|Проєкт без назви
o_unsaved|The project has unsaved changes in Orca|У проєкті Orca є незбережені зміни
o_plate|Plate %1$d|Стіл %1$d
o_empty|This plate is empty|Цей стіл порожній
o_filament|Filament|Філамент
o_lane|CANVAS lane|Доріжка CANVAS
o_multi|This plate uses several filaments: %1$s. Lanes are taken in the same order.|На цьому столі кілька філаментів: %1$s. Доріжки беруться в тому ж порядку.
o_slice|Slice|Нарізати
o_slicing|Slicing… %1$d%%|Нарізка… %1$d%%
o_not_sliced|Not sliced yet|Ще не нарізано
o_print|Print…|Друкувати…
o_print_q|Print plate %1$d?|Друкувати стіл %1$d?
o_send_only|Only send the file|Лише надіслати файл
o_fetching|Getting the G-code…|Отримую G-code…
o_sending|Sending to the printer… %1$d%%|Надсилаю на принтер… %1$d%%
o_sent|Sent: %1$s|Надіслано: %1$s
o_started|Print started|Друк запущено
o_changed|The plate changed in Orca meanwhile. Nothing was sent.|Стіл в Orca тим часом змінився. Нічого не надіслано.
o_bad_gcode|The lane cannot be changed in this G-code. Nothing was sent.|У цьому G-code не можна змінити доріжку. Нічого не надіслано.
o_not_free|The file is sent, but the printer is no longer free, so the print was not started.|Файл надіслано, але принтер уже зайнятий, тому друк не запущено.
o_lane_empty|%1$s is empty|%1$s порожня
o_lane_mismatch|%1$s holds %2$s, but the plate is sliced for %3$s|У %1$s стоїть %2$s, а стіл нарізано під %3$s
o_lane_nospool|%1$s has no spool linked, so the CANVAS may load it at the wrong temperature|До %1$s не прив’язано котушку, тож CANVAS може подати філамент не за тієї температури
o_anyway|Print anyway|Усе одно друкувати
"""
import html, pathlib
root = pathlib.Path(__file__).parent / "app/src/main/res"
rows = [l.split("|") for l in T.strip().splitlines()]
assert all(len(r) == 3 for r in rows), [r for r in rows if len(r) != 3]
for i, d in ((1, "values"), (2, "values-uk")):
    body = "".join(f'    <string name="{r[0]}">{html.escape(r[i], quote=False)}</string>\n' for r in rows)
    (root / d / "strings.xml").write_text(f"<resources>\n{body}</resources>\n")

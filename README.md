# NFC Switch for OPPO Find X9 Pro

Automatically switch the default NFC wallet between **OPPO Access Card** and **Google Wallet** on ColorOS. Choose apps in the UI. Opening one selects Google Wallet, moving between selected apps keeps it active, and leaving the last one restores Access Card.

Tested on **CPH2791 · Android 17 · ColorOS 17**. Other devices and firmware versions are unverified. The UI is in Russian. [Инструкция на русском](#инструкция-на-русском).

[Download signed APK / Скачать APK](https://github.com/ZixMai/oppo-nfc/releases/latest) · [Настройка MacroDroid для Mir Pay](MACRODROID.md)

## Getting started

For a signed build, install the APK from [Releases](https://github.com/ZixMai/oppo-nfc/releases/latest), run only the `adb ... pm grant` command below and continue with step 3. Release and debug builds use different signing keys. To build from source, follow all steps.

1. Build the debug APK with JDK 21, Android SDK Platform 36, Build Tools 35.0.0 and Platform Tools. Set `ANDROID_HOME` to the SDK directory or set `sdk.dir` in a local `local.properties`. On Windows use `gradlew.bat`.
2. Connect one authorized Android device by USB. The commands below target the primary user (0). Review the [wallet switching code](app/src/main/java/dev/oppo/nfcswitch/Wallet.kt) before granting the broad `WRITE_SECURE_SETTINGS` permission.

```sh
git clone https://github.com/ZixMai/oppo-nfc.git
cd oppo-nfc
./gradlew assembleDebug testDebugUnitTest lintDebug
adb -d install --user 0 -r app/build/outputs/apk/debug/app-debug.apk
adb -d shell pm grant --user 0 dev.oppo.nfcswitch android.permission.WRITE_SECURE_SETTINGS
```

3. Open **NFC Switch → Приложения** and select the apps that need Google Wallet as the default. The list starts empty.
4. Open **Служба NFC Switch**, enable the accessibility service in Android settings, return to the app and turn on **Автопереключение**. You can now disconnect USB. No root or companion app is required on the tested build.
5. Optionally enable usage access via **Статистика использования**. Version 0.1.2 checks recent resumed activities while the phone is unlocked and automation and its service are active. This provides a fallback when a window event is missed.
6. Turn on NFC separately. Test switching away from any reader. While connected by USB, run `sh tools/nfc-status.sh` with a selected app open, then again after returning Home.

### How it works

The [accessibility service](app/src/main/res/xml/focus.xml) listens for window state changes. It cannot retrieve the window hierarchy or perform gestures. The app stores the selected packages locally and requests no Internet permission.

The local journal holds the last 120 events including timestamps, selected package names, wallet changes and NFC status. It lives in private, non-backed-up storage. Use **Журнал переключений → Очистить** to clear it. The optional vibration confirms the Google wallet switch only. It does not confirm NFC readiness or a payment.

For explicit MacroDroid broadcasts see [the integration guide](#macrodroid). Manual commands pause automation. The sender must hold `WRITE_SECURE_SETTINGS`.

The switcher writes the hidden Android setting `nfc_payment_default_component` and checks the payment service through `CardEmulation`. On the tested firmware this also changes the wallet role. The component names are device-specific. Recheck compatibility after OS and Google Play services updates.

**The app does not turn NFC on or off.** If another automation disables the adapter, restoring Access Card alone may be insufficient. A force-stop may leave Google Wallet selected. Keep a physical access card available during testing.

### Removing access

Select Access Card, turn off automation and disable the accessibility service before revoking the permission or uninstalling.

```sh
adb -d shell pm revoke --user 0 dev.oppo.nfcswitch android.permission.WRITE_SECURE_SETTINGS
```

## Инструкция на русском

NFC Switch временно назначает Google Wallet кошельком по умолчанию для приложений из списка. После выхода на рабочий стол или перехода в другое приложение возвращается Access Card. При переходе между двумя выбранными приложениями Google Wallet остаётся активным.

**Готовый APK.** Скачайте файл с расширением `.apk` из [последнего релиза](https://github.com/ZixMai/oppo-nfc/releases/latest). Установите его, подключите телефон по USB с разрешённой отладкой и выполните команду ниже с компьютера с ADB для основного пользователя. Она выдаёт широкое право на изменение системных настроек. Затем переходите к шагу 3. Релиз 0.1.2 можно установить поверх релиза 0.1.1. У отладочной версии другая подпись.

```sh
adb -d shell pm grant --user 0 dev.oppo.nfcswitch android.permission.WRITE_SECURE_SETTINGS
```

**Сборка из исходников и общая настройка**

1. Установите JDK 21, Android SDK Platform 36, Build Tools 35.0.0 и Platform Tools. Задайте путь к SDK через `ANDROID_HOME` или `sdk.dir` в локальном файле `local.properties`.
2. Подключите телефон по USB, разрешите отладку и выполните [команды сборки и установки](#getting-started). Последняя команда выдаёт широкое право на изменение системных настроек. Приложение использует его для записи одного параметра выбора кошелька.
3. Откройте **NFC Switch → Приложения**. Выберите программы по названию или имени пакета. Изменения сохраняются сразу.
4. Нажмите **Служба NFC Switch** и включите службу в настройках специальных возможностей Android. Вернитесь в приложение и включите **Автопереключение**. После настройки компьютер можно отключить.
5. Включите NFC на телефоне. Для проверки через USB запустите `sh tools/nfc-status.sh` сначала при открытом выбранном приложении, затем на рабочем столе. Открытие самого NFC Switch для проверки будет выходом из выбранного приложения.

### Управление

- Задержка возврата настраивается на 300, 800 или 1500 мс. По умолчанию выбрано 800 мс.
- При выключении экрана по умолчанию срабатывает возврат без задержки. Эту функцию можно отключить.
- Плитка NFC Switch в быстрых настройках включает или приостанавливает автоматику. Ручная смена кошелька в приложении ставит автоматику на паузу.
- **Статистика использования** — дополнительное системное разрешение. При включённой автоматике и работающей службе на разблокированном телефоне приложение примерно раз в 1,2 с сверяет последние 5 секунд событий запуска. На Android 15+ запрашиваются только события ACTIVITY_RESUMED. Без разрешения работают события окон.
- Через 500 и 1500 мс после входа и при включении адаптера приложение перепроверяет кошелёк. При двух последовательных несовпадениях автоматика приостанавливается, чтобы не отменять ручной выбор.
- **Вибрация** по умолчанию выключена. Короткий сигнал подтверждает смену кошелька на Google Wallet. Дождитесь готовности самого платёжного приложения.
- **Журнал переключений** хранит последние 120 событий с временем, именами выбранных пакетов и состоянием кошелька в приватном каталоге без резервного копирования. Очистка доступна на экране журнала. Перед отправкой журнала кому-либо проверьте его содержимое.
- Если банк проверяет кошелёк сразу при запуске, заранее выберите Google Wallet вручную.
- Перед удалением выберите Access Card, отключите автоматику и службу. Для отзыва права записи используйте [команду отзыва](#removing-access).

### MacroDroid

**[Открыть пошаговую инструкцию MacroDroid](MACRODROID.md)** · Настройка двух триггеров для Mir Pay, контроль службы на ColorOS, проверка через журнал и разбор ошибок.

В действии **Send Intent** укажите **Target = Broadcast**, **Package = dev.oppo.nfcswitch**, **Class = dev.oppo.nfcswitch.MacroReceiver**. Поле **Action** принимает одну из трёх команд. Дополнительные параметры не нужны.

| Action | Назначение |
|---|---|
| `dev.oppo.nfcswitch.SYNC` | Сверить приложение и кошелёк по текущим правилам, не снимая паузу. Подходит для триггеров открытия и закрытия выбранных приложений. |
| `dev.oppo.nfcswitch.GOOGLE` | Вручную выбрать Google Wallet и поставить автоматику на паузу. |
| `dev.oppo.nfcswitch.ACCESS` | Вручную выбрать Access Card и поставить автоматику на паузу. |

Команды принимаются на разблокированном телефоне только от отправителя с системным правом `WRITE_SECURE_SETTINGS`. Для проверки через ADB выполните

```sh
adb -d shell am broadcast --user 0 -a dev.oppo.nfcswitch.SYNC -n dev.oppo.nfcswitch/.MacroReceiver
```

SYNC не запускает службу специальных возможностей. Если служба не подключена, для разовой сверки нужны доступ к статистике и недавнее событие запуска. Для восстановления службы в MacroDroid предусмотрен «Контроль спец. возможностей». После принудительной остановки Android может потребовать ручной запуск NFC Switch.

### Проверка и ограничения

На Android 16+ приложение подписывается на события поля NFC. Когда система сообщает о считывателе, смена кошелька откладывается до выхода из поля. Доставка этих событий зависит от устройства и NFC-сервиса. Окно считывания Access Card на ColorOS обрабатывается отдельно от обычного выхода на рабочий стол. Приложение не имеет доступа к результату платежа.

На OPPO Find X9 Pro с ColorOS 17 в отладочной сборке 0.1.2 через ADB проверили смену кошелька при запуске Mir Pay, приоритет Mir Pay в NFC, возврат к Access Card после выхода и приём команд. Отправку из редактора MacroDroid и события поля физического считывателя пока не проверяли. Оплату, проход через дверь, длительный простой, клоны и рабочий профиль не проверяли. Держите физический пропуск под рукой до проверки на своём считывателе.

После обновления прошивки или Google Play services проверьте совместимость [компонентов кошельков](app/src/main/java/dev/oppo/nfcswitch/Wallet.kt). При принудительной остановке программы Google Wallet может остаться выбранным. Вернуть Access Card можно через системные настройки платежей NFC. Если сторонняя автоматизация выключает NFC, проверьте её правила отдельно.

Модульные тесты запускаются командой `./gradlew testDebugUnitTest`. [Тест на устройстве](app/src/androidTest/java/dev/oppo/nfcswitch/WalletProbe.kt) действительно меняет системный кошелёк. Запускайте его только вручную на подготовленном устройстве с отключённой автоматикой и службой, вдали от считывателей.

Разработка вдохновлена проектом [NFCAutoSwitch](https://github.com/raymond1983-cyber/NFCAutoSwitch).

# Політика приватності «Новояворівськ+»

[English version below](#privacy-policy-of-novoyavorivsk)

Чинна з 27 грудня 2026 року. Стосується Android-застосунку «Новояворівськ+» (`com.iway1231.novoyavorivskplus`) та його сервера. Розробник: Іван-Дем'ян Тучапець.

**Коротко:** обліковий запис не потрібен, реклами й аналітики немає, адреси зберігаються у вашому телефоні, ми не продаємо даних.

## Що зберігається в телефоні

- адреси, які ви додали, та назви, які ви їм дали;
- останні отримані графіки, вибрана мова й тема, налаштування віджета та сповіщень;
- рекорди й незавершена партія мінігри.

Назви адрес застосунок нікуди не надсилає. Якщо у вашому телефоні ввімкнено резервне копіювання Android, ці дані можуть потрапити до вашої резервної копії в Google.

## Що надсилається на сервер застосунку

| Дані | Коли | Навіщо |
| --- | --- | --- |
| Номер групи відключень | для адрес Нафтогаз Тепло | отримати графік групи |
| Населений пункт, вулиця, номер будинку | лише якщо ви шукаєте або додали адресу Львівобленерго | дізнатися групу й відключення для будинку |
| IP-адреса | під час кожного запиту, як у будь-якому інтернет-з'єднанні | надати відповідь і обмежити надмірну кількість запитів |

Застосунок не просить доступу до геолокації, контактів, файлів, камери чи мікрофона і не знає вашого імені. Адресу не пов'язано з вашою особою чи пристроєм.

Дані передаються захищеним з'єднанням HTTPS.

## Кому передаються дані

- **Львівобленерго.** Щоб отримати графік для адреси Львівобленерго, яку ви вибрали, наш сервер запитує в сервісу оператора дані про вулицю. Номера будинку та вашої IP-адреси він не передає.
- **Tailscale.** З'єднання із сервером проходить через мережу цього постачальника. Зміст запитів для нього зашифровано.
- **GitHub.** Лише версія застосунку, завантажена з GitHub, раз на добу перевіряє там номер останньої версії. Адреси туди не надсилаються. Версія з Google Play цього не робить.

Більше нікому дані не передаються, не продаються й не використовуються для реклами.

Посилання в меню (банка monobank, LinkedIn, джерела даних) відкриваються в інших застосунках чи на сайтах, де діють їхні власні правила.

## Скільки зберігаються дані на сервері

- **Номер будинку** потрібен лише на час відповіді й не зберігається.
- **Відповіді оператора про вулиці** тимчасово зберігаються, щоб не повторювати запити та працювати під час збоїв в оператора. Вони стираються не пізніше ніж через добу після перезапуску сервера. У них не записано, хто й коли робив запит.
- **Лічильник запитів з IP-адреси** діє приблизно хвилину й видаляється автоматично.
- **Журнал сервера** містить назву запиту, код відповіді та тривалість, без IP-адрес і номерів будинків. Якщо сервіс оператора не відповів, у журнал може потрапити службовий номер вулиці. Старі записи журналу автоматично замінюються новими.

## Як видалити дані

Видаліть адресу хрестиком у застосунку, очистьте дані застосунку в налаштуваннях телефону або видаліть застосунок. На сервері немає облікового запису чи профілю, який потрібно видаляти окремо.

## Діти

Застосунок призначений для загальної аудиторії та не збирає свідомо даних про дітей.

## Зміни та запитання

Про зміни буде повідомлено на цій сторінці з новою датою. Запитання щодо приватності надсилайте через **Меню → Зв'язатися зі мною** в застосунку, на електронну пошту розробника, вказану на сторінці застосунку в Google Play, або через [GitHub](https://github.com/Iway1231/NovoyavorivskPlus/issues).

---

# Privacy policy of Novoyavorivsk+

Effective 27 December 2026. It covers the Android app «Новояворівськ+» (Novoyavorivsk+, `com.iway1231.novoyavorivskplus`) and its server. Developer: Ivan-Demian Tuchapets.

**In short:** no account, no ads, no analytics; your addresses are stored on your phone, and we do not sell data.

## Stored on your phone

- the addresses you add and the names you give them;
- the last schedules received, the chosen language and theme, widget and notification settings;
- the best scores and the unfinished round of the mini-game.

The names of addresses are never sent anywhere. If Android backup is on, this data may be included in your own Google backup.

## Sent to the app's server

| Data | When | Why |
| --- | --- | --- |
| Outage group number | for Naftogaz Teplo addresses | to get the schedule of the group |
| Town, street and building number | only when you look up or have added a Lvivoblenergo address | to find the group and outages of the building |
| IP address | with every request, as in any internet connection | to answer the request and limit excessive requests |

The app does not ask for location, contacts, files, camera or microphone, and does not know your name. An address is not linked to your identity or device.

Data is sent over an encrypted HTTPS connection.

## Who receives data

- **Lvivoblenergo.** To get the schedule for a Lvivoblenergo address you chose, our server asks the operator's service about the street. It does not pass on the building number or your IP address.
- **Tailscale.** The connection to the server goes through this provider's network. The content of the requests is encrypted for it.
- **GitHub.** Only the version downloaded from GitHub checks the latest version number there once a day. No addresses are sent. The Google Play version does not do this.

Data is not given to anyone else, not sold and not used for advertising.

Links in the menu (monobank, LinkedIn, data sources) open other apps or websites with their own rules.

## How long the server keeps data

- **The building number** is used only while answering and is not stored.
- **Operator answers about streets** are cached to avoid repeated requests and to keep working when the operator's service fails. They are erased no later than a day after the server restarts. They do not record who made a request or when.
- **The counter of requests from an IP address** lasts about a minute and is deleted automatically.
- **The server log** holds the request name, response code and duration, without IP addresses or building numbers. If the operator's service fails, the internal number of a street may appear in the log. Old log entries are automatically replaced by new ones.

## Deleting your data

Remove an address with the cross in the app, clear the app's data in the phone settings, or uninstall the app. The server has no account or profile that needs separate deletion.

## Children

The app is meant for a general audience and does not knowingly collect data about children.

## Changes and questions

Changes are published on this page with a new date. Send privacy questions through **Menu → Contact me** in the app, to the developer email shown on the app's Google Play page, or on [GitHub](https://github.com/Iway1231/NovoyavorivskPlus/issues).

# YMCAdventure

Єдиний плагін сервера Minecraft **YMC Adventure** (`Paper 26.3`, `Java 25`, 100% сумісність із Bedrock через Geyser/Floodgate, без клієнтських залежностей).

Поєднує інформаційну команду **`/ymcadventure`** та модульний рушій сезонних світових подій із першим сабмодом **`The First Settlement`** (*Перше поселення*, `25.12.2026 — 03.02.2027`, `Europe/Kyiv`).

## Команди

| Команда | Доступ | Опис |
| --- | --- | --- |
| `/ymcadventure` (`/ymc`) | Усі гравці | Версія плагіна, посилання на карту (`https://ymc.dynmap.me`) та короткий статус події |
| `/settlement` (`/fs`, `/firstsettlement`) | Усі гравці | Поточна віха поселення й орієнтир (після відкриття) |
| `/settlement journal` | Усі гравці | Особистий журнал: виконані контракти, фрагменти щоденника, прогрес полювання |
| `/settlement rewards` | Усі гравці | Отримання пам'ятних нагород Засновників (*Founder's Chronicle*, *Banner*, *Pioneer's Compass*) |
| `/settlement vote <назва>` | Усі гравці | Голосування за назву поселення (3–24 символи) |
| `/advadmin` (`/ymcadmin`) | `ymcadventure.admin` | `status`, `verify-structures`, `settlement locate\|setcenter <x> <z> [force]`, `construction list\|force-step\|resume`, `event start\|pause\|reset-timer`, `reload` |

## Ігрові правила

- **Ресурси.** Квота фази масштабується під кількість активних гравців і є умовою переходу далі (разом з очками прогресу). Кожна стадія споруди списує зі складу частку квоти тієї фази, що її відкрила.
- **Фінал.** Епілог настає за календарем, але недобудоване не з'являється безкоштовно: замовлення лишаються відкритими, споруди зводяться в міру постачання.
- **Пригоди.** Крім постачання є полювання (зокрема нічне й на павуків) та 4 експедиції з артефактами.
- **Захист.** Форпост не розміщується там, де є контейнери, рукотворні блоки або історія гравців у CoreProtect.
- **Оновлення конфігів.** Файли в `plugins/YMCAdventure/events/` мають пріоритет над JAR: після оновлення видаліть старий `contracts.yml`, щоб отримати нові контракти.

## Структура проєкту

```text
YMCAdventure/
├── build.gradle.kts                 # Gradle 9.9.4 + Paper 26.3 API + JUnit 5
├── settings.gradle.kts
├── build.ps1                        # Збірка, тести, копіювання у дзеркало та SFTP-деплой
├── deploy.bat                       # Запуск build.ps1 -Deploy
├── scripts/generate_structures.py   # Генератор 32 NBT-структур (DataVersion 5023)
├── src/main/java/me/yamtom/
│   ├── YMCAdventure.java            # Головний клас плагіна (SQLite WAL: ymc_adventure.db)
│   └── ymcadventure/
│       ├── core/                    # Життєвий цикл, авто-таймер, фази, масштабування, SQLite
│       ├── settlements/             # NBT-парсер, VisibilityGuard, черга будівництва, локатор
│       ├── contracts/               # 23 контракти + 3 сюжетні квести, GUI, нагороди
│       ├── npcs/                    # 6 ванільних Villager NPC + дієгетичні діалоги
│       ├── hooks/                   # Reflection-хуки BlueMap та CoreProtect
│       ├── events/                  # FirstSettlementModule
│       └── commands/                # YmcAdventureCommand, SettlementCommand, AdvAdminCommand
├── src/main/resources/
│   ├── plugin.yml
│   ├── config.yml
│   └── events/first_settlement/     # event.yml, phases.yml, contracts.yml, dialogues.yml, 32 .nbt
└── src/test/java/me/yamtom/ymcadventure/  # JUnit 5 тести
```

## Збірка й розгортання

- **Повна збірка + тести + копіювання у дзеркало** (`M:\minecraft-server-a00fe9d0\server\plugins\YMCAdventure.jar`):
  ```powershell
  powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
  ```
- **Збірка + деплой по SFTP із побайтовою перевіркою** (перед деплоєм обов'язково зупиніть сервер!):
  ```bat
  deploy.bat
  ```
  або `.\build.ps1 -Deploy` (додатково підтримується `-SkipTests` і `-Mirror <шлях>`).

Скрипт автоматично знаходить `JDK 25` (`.tools\jdk25.0.5_1`, `$Mirror\.tools\jdk-25`, `JAVA_HOME` або `PATH`) і `Gradle 9.9.4` (`.tools\gradle-9.9.4`, `$Mirror\.tools\gradle-9.9.4` або `PATH`). Для відправлення по SFTP використовуються `.venv`, `tools\sync.py` і ключі дзеркала.

## Конфігурація на сервері

Після першого запуску конфіги експортуються у `plugins/YMCAdventure/`:
- `config.yml` (`database.file: ymc_adventure.db`, `map_url`, `scheduler_interval_seconds: 20`)
- `events/first_settlement/{event,phases,contracts,dialogues}.yml`

Для застосування змін без перезапуску сервера виконайте `/advadmin reload`. База даних `ymc_adventure.db` (`-wal`, `-shm`) виключена з синхронізації через `sync-config.json`.

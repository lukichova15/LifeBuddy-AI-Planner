# Вимоги

## Реалізовані функціональні вимоги
| ID | Вимога | Де реалізовано |
|----|--------|----------------|
| FR-1 | Опис дня природною мовою, максимум 1000 символів | `PlanScreen.kt`, `PlanRequest` |
| FR-2 | Витягування справ через LLM із JSON-схемою | `services/ai_extractor.py` |
| FR-3 | Mock-екстрактор на правилах без ключа й мережі | `services/mock_extractor.py` |
| FR-4 | Фіксовані справи на своєму часі, гнучкі за пріоритетом 1→2→3 | `scheduler.py` |
| FR-5 | Обмеження `earliest` / `deadline` і залежності `after` (вечеря після приготування) | `scheduler.py` |
| FR-6 | Перерва 20 хв після понад 2 год розумової праці (high) поспіль | `scheduler.py` (`MAX_HEAVY_STREAK`, `REST_MIN`) |
| FR-7 | Справи не викидаються: скорочення 75% → 50% → мінімум (15 хв, відпочинок 30 хв), повернення часу по 15 хв, `overflow` | `scheduler.py` |
| FR-8 | Ділення легких справ на частини від 15 хв (до 3 частин) | `scheduler.py` (`_place_split`) |
| FR-9 | Проміжки від 10 хв стають «Вільним часом» | `scheduler.py` |
| FR-10 | Фільтр вигаданих справ («підготовка до сну») і дедуплікація | `routers/plan.py` |
| FR-11 | Попередження: сон, їжа, відпочинок, розумова праця, перетини, скорочення, низька енергія | `analysis.py` |
| FR-12 | Прогноз енергії з кроком 30 хв | `analysis.py`, `EnergyScreen.kt` |
| FR-13 | Редагування, видалення й додавання справ з перерахунком | `TaskEditDialog.kt`, `AppViewModel.kt`, `/api/analyze` |
| FR-14 | Погода на 3 дні з порадою, кеш 10 хв | `services/weather.py`, `EnergyScreen.kt` |
| FR-15 | Огляд тижня | `WeekScreen.kt` |
| FR-16 | Налаштування: підйом, сон, нагадування (5/10/15/30 хв), місто, тестове сповіщення | `SettingsScreen.kt` |
| FR-17 | Локальне збереження планів і налаштувань (SharedPreferences + Gson) | `LocalStore.kt` |
| FR-18 | Нагадування перед справами | `notifications/Reminders.kt` |
| FR-19 | Необов'язкова самооцінка стану 1–5 на екрані «План» (повторне натискання знімає вибір); рівень зберігається в плані й передається в `/api/plan` і `/api/analyze` | `PlanScreen.kt` (`FatigueSelector`), `AppViewModel.kt`, `PlanRepository.kt`, `Plan.kt`, `PlanDto.kt` |
| FR-20 | При рівні 1–2 автоперерва після понад 60 хв розумової праці підряд (замість 120) | `scheduler.py` (`_fatigue_thresholds`, `LOW_ENERGY_HEAVY_STREAK`) |
| FR-21 | При рівні 1–2 нижча стартова енергія, швидше падіння та порада з урахуванням стану | `analysis.py` (`FATIGUE_START_PENALTY`, `FATIGUE_DRAIN_MULTIPLIER`) |
| FR-22 | Валідація рівня: поза 1–5 або не число → 422 з українським текстом | `models.py` (`_check_fatigue_level`) |

## Нефункціональні вимоги
- Помилки мають формат `{"error", "code"}` і текст українською, без stack trace (`errors.py`).
- Ключ зберігається лише в `backend/.env` (у `.gitignore`), шаблон лежить у `.env.example`.
- Тести працюють у mock-режимі й не звертаються до мережі.
- Android обробляє стани Loading / Error / повтор без перезапуску. DTO мають nullable-поля, а мапінг з перевіркою працює через `toDomainOrNull`.
- HTTP дозволено лише до локального backend (`network_security_config.xml`).

## Незавершені функції
- Тижневе автопланування.
- Синхронізація між пристроями.
- Відновлення нагадувань після перезавантаження (немає BOOT_COMPLETED receiver).
- Гейміфікація.

## Критерії готовності (Definition of Done)
- `python -m pytest -q` у `backend/`: усі тести зелені (56 на кінець ЛР3).
- Android збирається (`gradlew assembleDebug`), unit-тести проходять (`gradlew test`).
- Ручні сценарії з `testing.md` проходять.
- Kotlin DTO (`PlanDto.kt`) відповідають Pydantic-моделям (`models.py`).
- Нова поведінка покрита тестами.
- У `git diff` немає секретів, `.idea`-шуму чи випадкових файлів.
- `docs/` і README відповідають коду.

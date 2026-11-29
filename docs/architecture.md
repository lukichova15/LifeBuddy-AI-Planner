# Архітектура

## Структура репозиторію
```
Projects/
├── app/                                  # Android (Kotlin, Jetpack Compose)
│   └── src/main/java/com/lukichova/lifebuddy/
│       ├── MainActivity.kt
│       ├── model/Plan.kt                 # доменні моделі (PlanTask, Plan, Settings, …)
│       ├── data/
│       │   ├── api/LifeBuddyApi.kt       # Retrofit-інтерфейс
│       │   ├── api/ApiClient.kt          # OkHttp + Gson, BASE_URL з BuildConfig
│       │   ├── dto/PlanDto.kt            # DTO = форма JSON + мапінг DTO ↔ модель
│       │   ├── PlanRepository.kt         # виклики API, перетворення помилок у PlanException
│       │   └── local/LocalStore.kt       # SharedPreferences + Gson
│       ├── notifications/Reminders.kt    # AlarmManager + канал сповіщень
│       └── ui/
│           ├── AppViewModel.kt           # єдиний ViewModel: плани, налаштування, погода
│           ├── LifeBuddyApp.kt           # навігація між 4 вкладками
│           ├── screens/{Plan,Week,Energy,Settings}Screen.kt, Dates.kt
│           └── components/{Components,TaskEditDialog}.kt
├── backend/                              # Python, FastAPI
│   ├── app/
│   │   ├── main.py                       # FastAPI-застосунок, /health
│   │   ├── config.py                     # Settings з .env (pydantic-settings)
│   │   ├── errors.py                     # AIServiceError, ExternalServiceError, обробники
│   │   ├── models.py                     # усі Pydantic-моделі
│   │   ├── routers/plan.py               # /api/plan, /api/analyze, вибір екстрактора
│   │   ├── routers/weather.py            # /api/weather
│   │   └── services/
│   │       ├── ai_extractor.py           # Gemini: SYSTEM_PROMPT, RESPONSE_SCHEMA
│   │       ├── mock_extractor.py         # правила-регулярки
│   │       ├── scheduler.py              # детермінований планувальник
│   │       ├── analysis.py               # попередження + прогноз енергії
│   │       └── weather.py                # Open-Meteo
│   ├── tests/test_api.py                 # 32 тести
│   └── examples/{valid,invalid}_request.json
└── docs/                                 # Knowledge Base
```

## Компоненти та відповідальність
| Компонент | Відповідальність | Чого не робить |
|-----------|------------------|----------------|
| Android UI + ViewModel | Введення, показ, редагування, стани запитів, нагадування, локальне збереження | Не будує розклад сам |
| PlanRepository | HTTP-виклики, перетворення помилок у текст для користувача | — |
| routers/plan.py | Оркестрація: екстрактор → межі дня → фільтри → scheduler → analysis | Бізнес-логіки розкладу не містить |
| ai_extractor / mock_extractor | Текст → `ExtractionResult` (справи, wake/sleep, advice) | Не ставить справи на час |
| scheduler.py | `ExtractedTask[]` → `ScheduledTask[]` | Не викликає AI й мережу |
| analysis.py | `ScheduledTask[]` → warnings + energy | Не змінює розклад |
| weather.py | Геокодинг і прогноз Open-Meteo | — |

## Потік даних: `POST /api/plan`
1. `AppViewModel.submit()` → `PlanRepository.createPlan()` → `PlanRequestDto(message, fallback_day_start, fallback_day_end)` зі значеннями з `Settings`.
2. FastAPI валідує `PlanRequest`. Помилка дає 422 у форматі `{"error","code":"validation_error","details"}`.
3. `get_extractor()` повертає `GeminiExtractor` (якщо `AI_PROVIDER=gemini`) або `MockExtractor`. Результат — `ExtractionResult`, провалідований Pydantic.
4. `_resolve_day()` визначає межі дня за пріоритетом: `day_start/day_end` → wake/sleep з тексту → fallback з налаштувань → 07:00–23:00.
5. Далі `_drop_unrequested()` і `_dedupe()`.
6. `build_schedule()` → `analyze()`.
7. `PlanResponse` → `PlanResponseDto.toDomainOrNull()` → `Plan` → `LocalStore` + `Reminders.reschedule()`.

## Потік даних: редагування
`AppViewModel.saveTask()/deleteTask()` → локальне збереження → `POST /api/analyze` (`day_start`, `day_end`, `tasks`) → оновлення warnings/energy. AI тут не викликається. Якщо запит не вдався, план лишається збереженим, а користувач бачить `syncError`.

## Підключення до backend
`BASE_URL = http://localhost:8000/` (`app/build.gradle.kts`) + `adb reverse tcp:8000 tcp:8000`. Альтернатива для емулятора — `10.0.2.2`.

## Відмінності від архітектури ЛР1
Firebase, Vector DB, Google Fit, Maps і Autotraining не реалізовані. Зберігання тільки локальне.

# ЛР5. Оптимізація архітектури backend (варіант Б)

## Вибір
- **Варіант:** Б — архітектура backend на FastAPI.
- **Сценарій:** `POST /api/plan` — «текст користувача → AI витягує справи → планувальник → аналізатор → план».
- **Зовнішня залежність за інтерфейсом:** AI-провайдер (Gemini SDK) → `TaskExtractor`.
- **Контрольне розширення:** fallback provider — при збої Gemini план складає mock і попереджає користувача.

Чому саме ця залежність: це єдина частина сценарію, що ходить у мережу, платна за лімітами й недетермінована. Планувальник і аналізатор уже були чистими функціями без мережі (інваріант 2), тож виносити їх за інтерфейс не було потреби.

## Проблеми початкової реалізації (стан після ЛР4)

| # | Проблема | Де в коді (до рефакторингу) | Наслідок |
|---|---|---|---|
| P1 | Router містив прикладну логіку: межі дня, фільтр вигаданих справ, дедуплікація, виклик планувальника й аналізатора, вибір поради, вимір часу | `app/routers/plan.py`: `_resolve_day` (р. 42), `_drop_unrequested` (р. 53), `_dedupe` (р. 59), тіло `create_plan` (р. 76–103) | Логіку сценарію неможливо перевірити без HTTP-клієнта; тести імпортували приватні функції router (`from app.routers.plan import _resolve_day`) |
| P2 | Composition root усередині router: глобальна змінна і вибір реалізації за конфігурацією | `app/routers/plan.py`: `_extractor` (р. 28), `get_extractor` з `global` (р. 31–39) | Router знав про конкретний `GeminiExtractor`; нову реалізацію (fallback) довелося б додавати в HTTP-шар |
| P3 | Інтерфейс провайдера оголошено в API-шарі, а провайдери залежали від HTTP-схеми | `class Extractor(Protocol)` у `routers/plan.py` (р. 22); `extract(self, req: PlanRequest)` в `ai_extractor.py` (р. 106) і `mock_extractor.py` (р. 103) | Інфраструктура залежала від формату HTTP-запиту (поля `fallback_*`, `fatigue_level`, які провайдеру не потрібні) |
| P4 | Один файл моделей для всього: HTTP-схеми, проміжний результат AI, розклад, погода | `app/models.py` (235 рядків) | Не видно, що є контрактом API, а що — внутрішньою моделлю; зміна внутрішньої моделі могла непомітно змінити контракт |
| P5 | Одна категорія помилок AI для всіх причин; помилки змішані з FastAPI-обробниками; HTTP-статус усередині винятку погоди | `app/errors.py`: `AIServiceError` (р. 12), `ExternalServiceError(message, status=404)` (р. 19), обробники там само (р. 49) | Неможливо по-різному реагувати на timeout і некоректний JSON; сервіс погоди знав про HTTP-статус |
| P6 | Немає резервного режиму: вичерпаний ліміт Gemini = помилка 503 для користувача | `known-limitations.md`, «Обмеження AI» | Користувач лишається без плану, хоча mock міг би його скласти |

## План рефакторингу (виконано малими кроками, після кожного — `pytest`)

| Крок | Що | Файли |
|---|---|---|
| 0 | Зафіксувати поведінку: 63 наявні тести + еталонні відповіді `/api/plan` на 5 прикладах | `tests/golden/plan_responses.json`, `tests/test_regression_golden.py` |
| 1 | Конфігурація і логування в `core/` | `core/config.py` (+ `ai_fallback_enabled`), `core/logging.py` |
| 2 | Доменні моделі та помилки окремо від HTTP | `domain/models.py`, `domain/errors.py` |
| 3 | Інтерфейс провайдера в домені | `domain/interfaces.py` (`TaskExtractor`) |
| 4 | HTTP-схеми окремо, з перетворенням у домен і назад | `schemas/plan.py` (`to_domain`, `from_domain`), `schemas/weather.py`, `schemas/errors.py` |
| 5 | Провайдери в інфраструктуру, вхід — `ExtractionQuery`, помилки — доменні категорії | `infrastructure/providers/gemini.py`, `mock.py` |
| 6 | Сценарій у сервіс з constructor injection | `services/plan_service.py` (`PlanService`, `AnalysisService`) |
| 7 | Composition root і DI | `infrastructure/providers/factory.py`, `api/dependencies.py` |
| 8 | Централізоване перетворення доменних помилок у HTTP | `api/error_handlers.py` |
| 9 | Тонкі routers | `api/routes/plan.py`, `weather.py`, `health.py`, `main.py` |
| 10 | Тести нової архітектури з fake-провайдером | `tests/fakes.py`, `tests/test_lab5_architecture.py` |
| 11 | Контрольне розширення: fallback provider | `infrastructure/providers/fallback.py`, `factory.py`, `plan_service.py` |
| 12 | Документація | `docs/*`, README |

Видалено: `app/config.py`, `app/errors.py`, `app/models.py`, `app/routers/`, `app/services/ai_extractor.py`, `app/services/mock_extractor.py` (вміст перенесено). Промпт Gemini, JSON-схема відповіді, правила mock, планувальник і аналізатор **не змінювались** (у `scheduler.py` і `analysis.py` змінено лише рядок імпорту).

## Що стало

```
Router (api/routes/plan.py)          приймає PlanRequest → to_domain() → service → PlanResponse.from_domain()
   ↓ Depends(get_plan_service)
PlanService (services/)              межі дня, фільтри, планувальник, аналізатор, порада, позначка fallback
   ↓ TaskExtractor (domain/interfaces.py)
Infrastructure (infrastructure/providers/)
   ├── GeminiExtractor   — RealProvider, єдине місце з google-genai
   ├── MockExtractor     — MockProvider на правилах
   └── FallbackExtractor — розширення: Gemini → при AIServiceError → Mock
Composition root: factory.build_extractor(settings) + api/dependencies.get_extractor
Помилки: domain/errors.py → api/error_handlers.py (таблиця DOMAIN_ERRORS)
```

| Компонент | Відповідальність до | Відповідальність після |
|---|---|---|
| `routes/plan.py` | валідація + логіка сценарію + вибір провайдера + вимір часу | лише HTTP: прийняти, викликати сервіс, повернути відповідь (3 рядки на endpoint) |
| `PlanService` | — | прикладний сценарій; отримує `TaskExtractor` і годинник через конструктор |
| `GeminiExtractor` | приймав `PlanRequest`, одна помилка на все | приймає `ExtractionQuery`, 4 категорії помилок |
| `factory` / `dependencies` | — (було в router) | вибір реалізації за конфігурацією, кеш на процес |
| `error_handlers` | у `errors.py` разом з класами помилок | лише мапінг «доменна помилка → статус і код» |

## Обробка помилок: технічна → доменна → HTTP

| Технічна причина | Доменна категорія | Без fallback | З fallback (за замовчуванням для Gemini) |
|---|---|---|---|
| Немає `GEMINI_API_KEY` | `AINotConfiguredError` | 503 `ai_unavailable` | 200, план від mock + попередження |
| `asyncio.TimeoutError` | `AITimeoutError` | 503 `ai_unavailable` | 200, план від mock + попередження |
| Мережа, ліміт 429, неправильний ключ | `AIUnavailableError` | 503 `ai_unavailable` | 200, план від mock + попередження |
| JSON не за схемою | `AIInvalidResponseError` | 503 `ai_unavailable` | 200, план від mock + попередження |
| Mock теж упав | `AIServiceError` | — | 503 `ai_unavailable` |
| Помилка в коді (будь-який інший виняток) | — | 500 `internal_error` | 500 `internal_error` (fallback **не** ховає баги) |

Для клієнта всі AI-категорії дають однаковий `code`, тож контракт з Android не змінився (D27). Категорії потрібні серверу: лог показує точну причину, а fallback реагує лише на збої провайдера.

## Тести
- До рефакторингу: **63** тести.
- Після: **94** = 63 наявні (змінено лише рядки імпорту, жодного assert) + 5 еталонних regression-тестів + 26 тестів архітектури й розширення.
- Жоден тест не ходить у мережу: Gemini перевіряється з підміненим клієнтом SDK (timeout, збій мережі, битий JSON, успіх).

## Висновок
**Переваги.** Router більше не містить логіки; сценарій перевіряється викликом `PlanService` з `FakeExtractor` без FastAPI і мережі. Gemini SDK ізольовано в одному файлі. Нову реалізацію провайдера (fallback) додано без жодної зміни в router і сервісі — лише нова обгортка й рядок у factory. Помилки класифіковані й мапляться в HTTP в одному місці. Еталонні тести довели, що відповіді API байт-у-байт ті самі, що до рефакторингу.

**Обмеження й архітектурний борг.**
- Доменні value objects (`ExtractedTask`, `ScheduledTask` тощо) лишились Pydantic-моделями і використовуються як частина HTTP-схем (`PlanResponse.tasks`). Це свідомий компроміс (D28): переписування планувальника на dataclass дало б великий ризик регресії без користі для сценарію.
- Сценарій погоди не рефакторився: `services/weather.py` напряму використовує `httpx` і повертає HTTP-схему. Наступний кандидат на інтерфейс `WeatherProvider`.
- Fallback-план гірший за якістю (mock розуміє лише типові формулювання); користувача про це попереджає перше попередження, але в Android немає окремої візуальної позначки.
- `get_extractor` кешується на процес: після зміни `.env` треба перезапустити сервер (як і раніше).

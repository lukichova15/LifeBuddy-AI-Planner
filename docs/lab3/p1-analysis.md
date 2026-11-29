> Прочитай docs/ai-instructions.md і всі файли в docs/,
  потім переглянь структуру репозиторію.
  Поясни: призначення системи, компоненти, потік даних від
  тексту користувача до розкладу на екрані,
  у яких файлах і функціях реалізовані виклик Gemini,
  планувальник, аналізатор і мапінг DTO на Android.
  Нічого не змінюй.

○ Thought for 11.2s (Targeting specific Android implemen...)
● Ran 2 commands (Get-ChildItem -Path ... ×2)
● Explored 20 files (architecture.m...) (ctrl+o to expand)

▸ Thought for 7s
  Уся документація в docs/ та структура репозиторію
  переглянуті (зміни не вносилися).
  ──────
  1. Призначення системи
  LifeBuddy — мобільний застосунок для Android із Python-
  бекендом, який допомагає студентам і молодим фахівцям
  уникати перевантаження та вигорання: користувач описує
  свій день природною мовою, система будує збалансований
  денний розклад (з перервами, проміжками вільного часу й
  без втрати справ), попереджає про перевантаження/брак
  сну чи їжі та будує прогноз рівня енергії.
  Ключовий архітектурний принцип (docs/decisions.md): AI
  відповідає лише за розбір вільного тексту в
  структурований список справ, а сам розклад, попередження
  та енергію рахує детермінований код.
  ──────
  2. Структура репозиторію та компоненти
  • Android-клієнт
  (app/src/main/java/com/lukichova/lifebuddy/ — Kotlin,
  Jetpack Compose):
      • UI та стан:
      app/src/main/java/com/lukichova/lifebuddy/ui/LifeBud
      dyApp.kt,
      app/src/main/java/com/lukichova/lifebuddy/ui/AppView
      Model.kt (єдиний ViewModel для планів, налаштувань і
      погоди), екрани
      app/src/main/java/com/lukichova/lifebuddy/ui/screens
      /PlanScreen.kt,
      app/src/main/java/com/lukichova/lifebuddy/ui/screens
      /WeekScreen.kt,
      app/src/main/java/com/lukichova/lifebuddy/ui/screens
      /EnergyScreen.kt,
      app/src/main/java/com/lukichova/lifebuddy/ui/screens
      /SettingsScreen.kt, компоненти
      app/src/main/java/com/lukichova/lifebuddy/ui/compone
      nts/Components.kt та
      app/src/main/java/com/lukichova/lifebuddy/ui/compone
      nts/TaskEditDialog.kt.
      • Мережа та дані:
      app/src/main/java/com/lukichova/lifebuddy/data/api/L
      ifeBuddyApi.kt,
      app/src/main/java/com/lukichova/lifebuddy/data/api/A
      piClient.kt,
      app/src/main/java/com/lukichova/lifebuddy/data/dto/P
      lanDto.kt,
      app/src/main/java/com/lukichova/lifebuddy/data/PlanR
      epository.kt, доменні моделі в
      app/src/main/java/com/lukichova/lifebuddy/model/Plan
      .kt.
      • Локальне збереження та сповіщення:
      app/src/main/java/com/lukichova/lifebuddy/data/local
      /LocalStore.kt (SharedPreferences + Gson),
      app/src/main/java/com/lukichova/lifebuddy/notificati
      ons/Reminders.kt (AlarmManager).
  • Backend (backend/app/ — Python, FastAPI, Pydantic v2):
      • Точка входу, конфіг, моделі, помилки:
      backend/app/main.py (/health), backend/app/config.py,
      backend/app/models.py, backend/app/errors.py (формат
      помилок {"error", "code"}).
      • Маршрутизатори: backend/app/routers/plan.py (POST
      /api/plan, POST /api/analyze),
      backend/app/routers/weather.py (GET /api/weather).
      • Сервіси: backend/app/services/ai_extractor.py
      (Gemini), backend/app/services/mock_extractor.py
      (офлайн-парсер на регулярках),
      backend/app/services/scheduler.py (планувальник),
      backend/app/services/analysis.py (попередження та
      енергія), backend/app/services/weather.py (Open-
      Meteo з кешем 10 хв).
      • Тести та приклади: backend/tests/test_api.py (32
      тести), backend/examples/.
  • Knowledge Base: docs/ (architecture.md, api-contract.
  md, ai-component.md, ai-evaluation.md, ai-instructions.
  md, decisions.md, known-limitations.md, project-
  overview.md, requirements.md, testing.md, lab3-report.md,
  lab3/plan-A.md).
  ──────
  3. Потік даних: від тексту користувача до розкладу на
  екрані
  1. Введення на Android: На екрані
  app/src/main/java/com/lukichova/lifebuddy/ui/screens/Pla
  nScreen.kt:82-107 користувач обирає дату, вводить текст
  у OutlinedTextField (оновлюється AppViewModel.input
  через onInputChange, ліміт MAX_LENGTH = 1000) і натискає
  кнопку «Спланувати» / «Перепланувати», що викликає
  AppViewModel.submit().
  2. Запит на бекенд: AppViewModel.load() переводить
  planState у RequestState.Loading і викликає
  PlanRepository.createPlan(), який формує
  PlanRequestDto(text, settings.wakeTime, settings.
  sleepTime) і через Retrofit (LifeBuddyApi.createPlan())
  надсилає POST /api/plan.
  3. Валідація та екстракція на бекенді: FastAPI валідує
  PlanRequest (backend/app/models.py). У create_plan()
  залежність get_extractor() повертає GeminiExtractor або
  MockExtractor, і await extractor.extract(req) повертає
  ExtractionResult (справи, wake_time, sleep_time, advice).
  4. Межі дня та фільтрація: У create_plan() викликаються
  _resolve_day(req, extraction) (пріоритет: req.
  day_start/day_end → wake_time/sleep_time з тексту →
  fallback_day_start/end з налаштувань → 07:00–23:00),
  потім _drop_unrequested() (відсіює незгадану «підготовку
  до сну») і _dedupe().
  5. Побудова розкладу й аналіз: Якщо справи є,
  build_schedule(tasks, day_start, day_end) будує список
  ScheduledTask, далі analyze(scheduled, day_start,
  day_end) рахує warnings і energy. Усе повертається як
  JSON (PlanResponse).
  6. Мапінг, збереження та відображення: PlanRepository.
  createPlan() мапить PlanResponseDto в доменний Plan
  через dto.toDomainOrNull(date, text). AppViewModel.
  savePlan() оновлює plans, викликає store.
  savePlans(plans)
  (app/src/main/java/com/lukichova/lifebuddy/data/local/Lo
  calStore.kt) та Reminders.reschedule(...). Compose
  реактивно перемальовує
  app/src/main/java/com/lukichova/lifebuddy/ui/screens/Pla
  nScreen.kt:119-139: SummaryCard, до 2 WarningCard і
  список TaskCard.
  7. Ручне редагування (додатковий потік): AppViewModel.
  saveTask() / deleteTask() зберігають план локально й
  викликають reanalyze() → PlanRepository.analyze() → POST
  /api/analyze (analyze_plan()), де запускається лише
  analyze() без AI і планувальника.
  ──────
  4. Де реалізовані ключові механізми (файли та функції)
  • Виклик Gemini:
      • backend/app/services/ai_extractor.py:
          • Клас GeminiExtractor:
              • __init__() — створює genai.Client(...,
              http_options=types.
              HttpOptions(api_version="v1beta")).
              • extract() — формує GenerateContentConfig
              (SYSTEM_PROMPT, RESPONSE_SCHEMA,
              temperature=0.2, thinking_budget=0) та
              асинхронно викликає self._client.aio.models.
              generate_content(...) під
asyncio.wait_for(...,
              timeout=self._timeout).
          • parse_ai_response() — валідує JSON через
          ExtractionResult.model_validate_json().
      • Вибір реалізації: get_extractor() та виклик у
      create_plan() в backend/app/routers/plan.py.
  • Планувальник:
      • backend/app/services/scheduler.py:
          • build_schedule() — головна точка входу:
          ставить фіксовані справи, впорядковує гнучкі,
          запускає цикли скорочення тривалості (75% → 50%
          → мінімум) при нестачі місця, повертає вільний
          час по 15 хв (спершу пріоритетнішим), додає
          overflow-справи після кінця дня та заповнює
          проміжки ≥ 10 хв слотом «Вільний час».
          • Допоміжні функції: _infer_dependencies()
          (підстраховка after для їжі після готування),
          _order(), _attempt(), _place() (перевірка серії
          MAX_HEAVY_STREAK = 120 та вставка автоперерви
          REST_MIN = 20 через _chain_before() /
          _chain_after()), _place_split() (ділення справ
          на частини від 15 хв), _scaled(), _free_gaps().

  • Аналізатор:
      • backend/app/services/analysis.py:
          • analyze() — перевіряє вихід за межі сну
          (overflow), тривалість сну, наявність прийомів
          їжі, обсяг відпочинку, сумарну розумову працю (з
          пріоритетом легшої діяльності при перетині через
          ACTIVITY_PRIORITY), перетини після ручного
          редагування, скорочені справи та низьку енергію;
          сортує warnings за LEVEL_ORDER.
          • _energy_forecast() — похвилинна евристика з
          ENERGY_DELTA та точками прогнозу з кроком 30 хв.
          • Допоміжні: _interval(), _activity(),
          _fmt_hours().

  • Мапінг DTO на Android:
      •
      app/src/main/java/com/lukichova/lifebuddy/data/dto/P
      lanDto.kt:
          • JSON → доменна модель:
          PlanResponseDto.toDomainOrNull(),
          TaskDto.toDomainOrNull(),
          WarningDto.toDomainOrNull(),
          EnergyDto.toDomainOrNull(),
          WeatherDto.toDomainOrNull(), enumOrNull().
          • Доменна модель → JSON: PlanTask.toDto()
          (використовується для AnalyzeRequestDto у
          PlanRepository.analyze()).
      • Викликається з PlanRepository.createPlan(),
      PlanRepository.analyze() та PlanRepository.weather().


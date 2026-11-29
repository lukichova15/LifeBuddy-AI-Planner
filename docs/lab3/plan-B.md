 Треба додати функцію «Самооцінка втоми»: користувач у
  застосунку обирає рівень втоми 1–5,
  він передається на backend, і при низькому рівні (1–2)
  планувальник частіше ставить перерви
  після розумової праці, а аналізатор враховує втому в
  прогнозі енергії та порадах.
  Сформуй план мінімальними кроками, критерії готовності для
  кожного кроку і список файлів.
  Код поки не пиши.

○ Thought for 5.0s (Mandate dictates reading specific do...)
● Explored 1 file (ai-instructions.md)
● Ran (Get-ChildItem -Recurse -Depth 3 -Name)
● Explored 3 files (architecture.md, api-contract.md, kn...)
● Ran (Get-ChildItem -Path app\src -Recurse -File -Name)
● Explored 23 files (models.py, pla...) (ctrl+o to expand)

▸ Thought for 26s
  Документацію з docs/ (docs/architecture.md,
  docs/api-contract.md, docs/known-limitations.md та
  супутні файли) і структуру репозиторію переглянуто. Код
  не змінювався.
  ──────
  Як зараз працює релевантна частина
  1. Запит із Android і API-контракт
      • На екрані планування
      app/src/main/java/com/lukichova/lifebuddy/ui/screens
      /PlanScreen.kt:47-107 користувач вводить опис дня і
      натискає «Спланувати» / «Перепланувати», що викликає
      AppViewModel.submit() → load() у
      app/src/main/java/com/lukichova/lifebuddy/ui/AppView
      Model.kt:81-104.
      • PlanRepository.createPlan() у
      app/src/main/java/com/lukichova/lifebuddy/data/PlanR
      epository.kt:30-36 надсилає PlanRequestDto(message,
      fallback_day_start, fallback_day_end) із
      app/src/main/java/com/lukichova/lifebuddy/data/dto/P
      lanDto.kt:18-22 на POST /api/plan.
      • Після ручного редагування або видалення задачі
      AppViewModel.reanalyze()
      (app/src/main/java/com/lukichova/lifebuddy/ui/AppVie
      wModel.kt:144-156) викликає PlanRepository.analyze()
      (app/src/main/java/com/lukichova/lifebuddy/data/Plan
      Repository.kt:39-46), який надсилає
      AnalyzeRequestDto(day_start, day_end, tasks) на POST
      /api/analyze.
      • Відповідні Pydantic-моделі PlanRequest і
      AnalyzeRequest у backend/app/models.py:36-70 та
      backend/app/models.py:181-190 зараз не мають поля
      самооцінки втоми / ресурсу.
  2. Планувальник і перерви
      • У backend/app/routers/plan.py:76-83 функція
      create_plan() після витягнення справ викликає
      build_schedule(tasks, day_start, day_end).
      • У backend/app/services/scheduler.py:25-26 поріг
      безперервної розумової праці зафіксований модульною
      константою MAX_HEAVY_STREAK = 120 (хв), а тривалість
      перерви — REST_MIN = 20 (хв).
      • Функція _place()
      (backend/app/services/scheduler.py:85-113) через
      _chain_before() і _chain_after() перевіряє, чи не
      перевищує сумарний блок задач із load == "high"
      поріг MAX_HEAVY_STREAK, і за потреби вставляє слот
      Відпочинок (REST_MIN) перед задачею.
      build_schedule(), _attempt() і _place_split() зараз
      не приймають індивідуального порогу на запит (це
      також зазначено в docs/known-limitations.md:9).
  3. Аналізатор енергії та порад
      • Функція analyze() у
      backend/app/services/analysis.py:43-125 викликається
      і з create_plan(), і з analyze_plan() у
      backend/app/routers/plan.py:111-113.
      • Прогноз енергії _energy_forecast()
      (backend/app/services/analysis.py:127-137) обчислює
      стартовий рівень лише зі сну (100 - max(0, 8 * 60 -
      sleep_min) / 60 * 10, обмежено в межах 40.0..100.0)
      і похвилинно змінює його за словником ENERGY_DELTA.
      • Поради (warnings) у analyze() перевіряють вихід за
      час сну, тривалість сну, їжу, відпочинок, сумарну
      розумову працю (>= 8 год / >= 10 год), перетини,
      скорочення та падіння енергії < 30%, не враховуючи
      стан користувача.
  ──────
  План реалізації мінімальними кроками

  Крок 1. Розширення API-контракту та валідації

  • Що зробити:
      • Додати необов'язкове поле рівня самопочуття/втоми
      (діапазон 1..5, за замовчуванням None) у PlanRequest
      і AnalyzeRequest з валідацією (текст помилки
      українською при виході за межі 1..5).
      • Синхронно додати відповідне поле у PlanRequestDto
      та AnalyzeRequestDto на Android і задокументувати
      його в контракті.
      • Додати тести валідації (валідні значення 1..5,
      відсутність поля для зворотної сумісності, 422
      validation_error для 0 або 6).
  • Критерій готовності:
      • POST /api/plan і POST /api/analyze приймають
      значення 1..5 або відсутнє поле; некоректне значення
      повертає 422 у форматі {"error", "code":
      "validation_error", "details"}.
      • Контракт на backend, Android DTO і в docs/
      узгоджені.
      • cd backend && python -m pytest -q та .\gradlew.bat
      assembleDebug проходять без помилок.
  • Файли:
      • backend/app/models.py
      •
      app/src/main/java/com/lukichova/lifebuddy/data/dto/P
      lanDto.kt
      • docs/api-contract.md
      • backend/tests/test_api.py


  Крок 2. Урахування рівня у планувальнику (scheduler.py)
  • Що зробити:
      • Параметризувати поріг безперервної розумової праці
      в build_schedule(), _attempt(), _place() та
      _place_split() (прибравши залежність від єдиного
      глобального MAX_HEAVY_STREAK).
      • При низькому рівні (1–2) зменшити поріг перед
      вставкою перерви (наприклад, до 60 хв замість 120
      хв), щоб перерви після розумової праці ставилися
      частіше; при 3–5 або None зберегти 120 хв.
      • Прокинути параметр із PlanRequest у create_plan().
      • Додати тести планувальника та API на частіші
      перерви при рівні 1–2 і стандартні при 3–5 / None.
  • Критерій готовності:
      • Планувальник лишається детермінованим (без AI та
      мережі).
      • При рівні 1 або 2 автоперерва з'являється після
      коротшої серії задач із load="high", ніж при рівні
      3–5; існуючі тести планувальника не зламані.
      • cd backend && python -m pytest -q проходить із
      новими тестами.
  • Файли:
      • backend/app/services/scheduler.py
      • backend/app/routers/plan.py
      • backend/tests/test_api.py
  Крок 3. Урахування рівня в аналізаторі (analysis.py)

  • Що зробити:
      • Додати опційний параметр рівня до analyze() і
      _energy_forecast().
      • Скоригувати прогноз енергії (при рівні 1–2 —
      нижчий стартовий запас енергії та/або швидше
      виснаження під час навантаження, із збереженням меж
      0..100).
      • Додати/адаптувати попередження в warnings при
      низькому рівні 1–2 (порада берегти ресурс, планувати
      легший темп і перерви; за потреби — нижчий поріг
      попередження про тривалу розумову працю).
      • Передавати рівень у analyze() в обох маршрутах:
      create_plan() (/api/plan) і analyze_plan()
      (/api/analyze).
      • Додати тести в test_api.py для обох ендпоінтів.
  • Критерій готовності:
      • Аналізатор лишається детермінованим.
      • За однакового набору задач крива energy при рівні
      1–2 нижча, ніж при 3–5, а в warnings присутня
      відповідна порада українською.
      • Повторний аналіз через POST /api/analyze також
      враховує переданий рівень.
      • cd backend && python -m pytest -q проходить.
  • Файли:
      • backend/app/services/analysis.py
      • backend/app/routers/plan.py
      • backend/tests/test_api.py
  Крок 4. Інтерфейс вибору рівня 1–5 на Android і передача
  на backend

  • Що зробити:
      • Додати поле рівня самопочуття/втоми (nullable або
      з дефолтом, щоб старі збережені плани в
      app/src/main/java/com/lukichova/lifebuddy/data/local
      /LocalStore.kt читалися без збоїв) у доменну модель
      Plan.
      • В AppViewModel зберігати поточний вибір
      користувача (1..5), передавати його у
      PlanRepository.createPlan(), зберігати у створеному
      Plan і передавати з plan у PlanRepository.analyze()
      під час reanalyze().
      • На екрані PlanScreen додати компактний селектор
      1–5 (наприклад, ряд FilterChip з підписом, що
      позначають крайні значення 1 і 5).
  • Критерій готовності:
      • Користувач обирає рівень 1–5 у застосунку,
      значення передається на /api/plan і повторно на
      /api/analyze при ручному редагуванні задач.
      • Наявні збережені плани в SharedPreferences
      відкриваються без падінь.
      • .\gradlew.bat assembleDebug та cd backend &&
      python -m pytest -q проходять.
  • Файли:
      •
      app/src/main/java/com/lukichova/lifebuddy/model/Plan
      .kt
      •
      app/src/main/java/com/lukichova/lifebuddy/data/PlanR
      epository.kt
      •
      app/src/main/java/com/lukichova/lifebuddy/ui/AppView
      Model.kt
      •
      app/src/main/java/com/lukichova/lifebuddy/ui/screens
      /PlanScreen.kt

  Крок 5. Актуалізація документації та прикладів

  • Що зробити:
      • Оновити опис реалізованих вимог, технічних
      обмежень, рішень, сценаріїв тестування, прикладів та
      кількість тестів у документації.
  • Критерій готовності:
      • Документація відповідає коду й контракту; пройдено
      фінальний прогін cd backend && python -m pytest -q
      та .\gradlew.bat assembleDebug.
  • Файли:
      • docs/known-limitations.md
      • docs/requirements.md
      • docs/decisions.md
      • docs/testing.md
      • README.md

  ──────
  Одне уточнення перед стартом

  У формулюванні «при низькому рівні (1–2) планувальник
  частіше ставить перерви» шкала 1–5 працює як оцінка
  ресурсу/енергії (1 — сильна втома / мало сил, 5 —
  бадьорий / багато сил), тому в UI варто підписати це
  явно (наприклад, 1 — виснажений … 5 — сповнений сил).
  Підтвердьте, будь ласка, чи підходить таке трактування
  шкали та чи можемо переходити до Кроку 1.
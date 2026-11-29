
> Треба додати функцію «Самооцінка втоми»: користувач у
  застосунку обирає рівень втоми 1–5,
  він передається на backend, і при низькому рівні (1–2)
  планувальник частіше ставить перерви
  після розумової праці, а аналізатор враховує втому в
  прогнозі енергії та порадах.
  Сформуй план мінімальними кроками, критерії готовності для
  кожного кроку і список файлів.
  Код поки не пиши.

  План мінімальними кроками

  Крок 1. Контракт API на backend (PlanRequest і
  AnalyzeRequest)
  Додати опційне поле (наприклад, fatigue_level: int =
  Field(default=3, ge=1, le=5)) до PlanRequest і
  AnalyzeRequest у backend/app/models.py. Значення за
  замовчуванням 3 зберігає зворотну сумісність зі старими
  запитами й наявними тестами.

  Критерії готовності:

  • POST /api/plan і POST /api/analyze приймають ціле
  значення 1..5, а без нього використовують 3.
  • Значення поза діапазоном (0, 6, нечислові) повертають
  контрольовану відповідь 422 через існуючий обробник
  валідації.
  ──────
  Крок 2. Частіші перерви у планувальнику при рівні 1–2
  У backend/app/services/scheduler.py параметризувати
  поріг безперервної розумової праці в build_schedule (та
  передавати його в _attempt / _place замість жорсткої
  константи MAX_HEAVY_STREAK = 120):
  • для рівня 3–5 залишити 120 хв;
  • для рівня 1–2 зменшити поріг (наприклад, 60 хв для 1 і
  90 хв для 2, або єдині 60 хв для 1–2), щоб _place і
  _place_split частіше вставляли слот "Відпочинок"
  (REST_MIN = 20 хв) після/між задачами з load == "high".
  У backend/app/routers/plan.py передати параметр із req у
  build_schedule в create_plan.
  Критерії готовності:
  • При 1–2 між/після блоків розумової праці (load ==
  "high") перерви з'являються частіше, ніж при 3–5
  (зокрема там, де 2 години раніше не переривались).
  • При 3–5 розклад збігається з поточною поведінкою
  планувальника.
  ──────
  Крок 3. Врахування втоми в аналізаторі (прогноз енергії
  та поради)

  У backend/app/services/analysis.py додати параметр рівня
  (1..5, за замовчуванням 3) у analyze і _energy_forecast:

  • Прогноз енергії: при рівні 1–2 знижувати стартовий
  рівень енергії в _energy_forecast (і за потреби
  підсилювати спад на high-навантаженні), при 4–5 —
  залишати базовий/трохи вищий старт, у межах 0..100.
  • Поради (warnings): при 1–2 додавати попередження з
  рекомендацією робити частіші перерви або зменшити
  розумове навантаження (і жорсткіше попередження, якщо
  сумарно багато high-справ або мало відпочинку).
  • У backend/app/routers/plan.py передавати параметр
  рівня в analyze як у create_plan, так і в analyze_plan
  (щоб після ручного редагування прогнози та поради також
  враховували самооцінку).
  Критерії готовності:

  • Для одного й того самого списку задач при рівні 1–2
  крива energy нижча, ніж при 3–5, і в warnings є порада
  щодо втоми/відновлення.
  • POST /api/analyze повертає оновлений прогноз енергії
  та поради відповідно до переданого рівня.
  ──────
  Крок 4. Автотести backend
  У backend/tests/test_api.py додати тести на:
  • валідацію 1..5 (некоректні значення дають 422);
  • build_schedule при 1–2 проти 3 (більше перерв після
  розумової праці);
  • analyze / POST /api/analyze і POST /api/plan при 1–2
  (нижчий прогноз енергії, наявна порада щодо втоми).
  Критерії готовності:

  • Усі існуючі 28 тестів та нові тести проходять (pytest
  завершується з кодом 0).
  ──────
  Крок 5. Моделі, DTO та репозиторій в Android
  1. У
  app/src/main/java/com/lukichova/lifebuddy/model/Plan.kt
  додати збереження обраного рівня до Plan (краще nullable
  val fatigueLevel: Int? = null із геттером ?: 3 або
  нормалізацією в 1..5, щоб старі плани зі
  SharedPreferences у
  app/src/main/java/com/lukichova/lifebuddy/data/local/Loc
  alStore.kt після десеріалізації Gson не мали 0).
  2. У
  app/src/main/java/com/lukichova/lifebuddy/data/dto/PlanD
  to.kt додати поле @SerializedName("fatigue_level") у
  PlanRequestDto та AnalyzeRequestDto, а також передавати
  його в PlanResponseDto.toDomainOrNull.
  3. У
  app/src/main/java/com/lukichova/lifebuddy/data/PlanRepos
  itory.kt передавати рівень у createPlan і брати його з
  plan у analyze.

  Критерії готовності:
  • Android-проєкт компілюється без помилок.
  • Запити createPlan і analyze містять коректне поле 1..5,
  а старі збережені плани в LocalStore безпечно читаються
  без передачі 0 на сервер.
  ──────
  Крок 6. ViewModel та UI вибору рівня (1–5)
  1. У
  app/src/main/java/com/lukichova/lifebuddy/ui/AppViewMode
  l.kt додати стан обраного рівня (за замовчуванням 3),
  метод його зміни (1..5) і передачу в repository.
  createPlan(...) у load(...).
  2. У
  app/src/main/java/com/lukichova/lifebuddy/ui/screens/Pla
  nScreen.kt додати компактний вибір 1–5 (наприклад, рядок
  із 5 FilterChip або кнопок вибору з коротким підписом
  шкали 1 — виснажений … 5 — бадьорий) біля поля опису дня
  / кнопки планування.
  Критерії готовності:
  • Користувач може обрати будь-яке значення 1..5 перед
  натисканням «Спланувати» / «Перепланувати».
  • При виборі 1 або 2 у сформованому плані з'являються
  частіші перерви після розумової праці, а на вкладці
  «Енергія»
  (app/src/main/java/com/lukichova/lifebuddy/ui/screens/En
  ergyScreen.kt) та у попередженнях відображаються
  оновлені прогноз і поради.
  • Після ручного редагування чи додавання справи
  перерахунок через /api/analyze зберігає врахування
  обраної втоми.
  ──────
  Список файлів
  Backend:
  • backend/app/models.py — додати поле рівня (1–5) та
  валідацію у PlanRequest і AnalyzeRequest.
  • backend/app/services/scheduler.py — параметризувати
  ліміт безперервної розумової праці залежно від рівня
  втоми.
  • backend/app/services/analysis.py — врахувати рівень
  втоми у _energy_forecast і формуванні warnings.
  • backend/app/routers/plan.py — прокинути поле з
  PlanRequest/AnalyzeRequest у build_schedule і analyze.
  • backend/tests/test_api.py — додати тести валідації,
  планувальника та аналізатора.

  Android:

  •
  app/src/main/java/com/lukichova/lifebuddy/model/Plan.kt
  — збереження рівня (1–5) у моделі Plan (з безпечним
  значенням для старих записів).
  •
  app/src/main/java/com/lukichova/lifebuddy/data/dto/PlanD
  to.kt — поле fatigue_level у PlanRequestDto,
  AnalyzeRequestDto та мапінг у toDomainOrNull.
  •
  app/src/main/java/com/lukichova/lifebuddy/data/PlanRepos
  itory.kt — передача рівня в createPlan і analyze.
  •
  app/src/main/java/com/lukichova/lifebuddy/ui/AppViewMode
  l.kt — стан обраного рівня та інтеграція з load(...).
  •
  app/src/main/java/com/lukichova/lifebuddy/ui/screens/Pla
  nScreen.kt — UI-елемент вибору рівня 1–5 із поясненням
  шкали.

  Документація (опційно, після реалізації):

  • README.md — оновити таблицю полів POST /api/plan і
  правила планувальника.

  Якщо план підходить (і підтверджуєте трактування шкали:
  1–2 = сильна втома / низький ресурс), скажіть — перейду
  до реалізації по кроках.

# ЛР4 — Локальна історія запитів (Room) + офлайн-черга

Специфікація для coding agent. Рівень: **базовий + підвищений**.
Перед початком прочитай `docs/ai-instructions.md`, `docs/architecture.md`, `docs/api-contract.md` і поточний код Android-клієнта (ViewModel, репозиторій API, локальне сховище планів, екрани).

---

## 0. Межі роботи

- **Backend не змінюється.** Контракт API (`docs/api-contract.md`) не змінюється. Backend-тести (56) мають і далі проходити.
- Поточне збереження планів по днях (SharedPreferences) **залишається** — це «робоча копія» плану, яку користувач редагує. Історія — окремий журнал.
- Основний сценарій ЛР2–3 (опис дня → план → правки → `/api/analyze` → тиждень/енергія/нагадування/самооцінка втоми) має працювати як раніше.
- Тексти інтерфейсу — українською, звертання на «ти».
- Не логувати текст запиту користувача в Logcat.

## 1. Ключові рішення (додати в `docs/decisions.md` як D20–D24)

| ID | Рішення | Причина |
|---|---|---|
| D20 | Історія зберігається в **Room** (SQLite), а не в SharedPreferences | Потрібні сортування, вибірка за id, атомарні умовні оновлення статусу (захист від подвійного надсилання), схема з версіями для майбутніх міграцій |
| D21 | Історія **окрема** від робочої копії плану дня | Запис історії — незмінний історичний результат AI. Ручні правки плану не змінюють історію, а новий запуск AI створює **новий** запис, а не перезаписує старий |
| D22 | Запис зі статусом «Готово» створюється **лише** після повної валідної відповіді backend | Помилки backend, мережеві помилки й неповні відповіді не можна показувати як готові результати |
| D23 | Офлайн-запит потрапляє в чергу **лише за явною дією** користувача («Зберегти як «Очікує»») і надсилається **лише вручну** | Передбачувано для користувача; немає фонових циклів повторів і «шторму» запитів |
| D24 | Перехід у «Надсилається» — **атомарний умовний UPDATE** у БД (`WHERE status IN ('PENDING','ERROR')`) + блокування кнопки в UI | Два одночасні натискання не можуть відправити той самий запит двічі, навіть якщо UI не встиг оновитися |

## 2. Модель запису

Таблиця `history_records`, база `lifebuddy.db`, версія 1.

| Поле (колонка) | Тип | Приклад | Призначення |
|---|---|---|---|
| `id` | Long, PK, autoGenerate | 42 | Локальний ідентифікатор |
| `created_at` | Long (epoch ms) | 2026-12-07 14:30 | Час створення запису (для сортування) |
| `completed_at` | Long? | 2026-12-07 14:30 | Час отримання результату (null, поки не готово) |
| `plan_date` | String `yyyy-MM-dd` | 2026-12-08 | День, для якого будувався план |
| `input_text` | String (≤1000) | «Пари до 13:00, потім…» | Опис дня (показується повністю в деталях) |
| `fatigue_level` | Int? | 2 | Самооцінка 1–5 або null |
| `request_json` | String | `{"message":…}` | Точний знімок запиту `/api/plan` (Gson) — для повторного надсилання |
| `status` | String | `DONE` | `PENDING` / `SENDING` / `DONE` / `ERROR` |
| `result_json` | String? | `{"schedule":[…]}` | Повна відповідь `/api/plan` (Gson); лише для `DONE` |
| `result_summary` | String? | «12 справ · 3 попередження · мін. енергія 40%» | Короткий результат для списку |
| `error_message` | String? (≤200) | «Немає зв'язку з сервером» | Коротке повідомлення для користувача; лише для `ERROR` |
| `attempts` | Int | 1 | Кількість спроб надсилання |

Час зберігаємо як epoch ms (без TypeConverter), форматуємо в UI у локальному часовому поясі (`dd.MM.yyyy HH:mm`).
`input_summary` **не зберігаємо** — обчислюємо з `input_text` (див. розділ 7).

```kotlin
@Entity(
    tableName = "history_records",
    indices = [Index("created_at"), Index("status")]
)
data class HistoryRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    @ColumnInfo(name = "plan_date") val planDate: String,
    @ColumnInfo(name = "input_text") val inputText: String,
    @ColumnInfo(name = "fatigue_level") val fatigueLevel: Int? = null,
    @ColumnInfo(name = "request_json") val requestJson: String,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "result_json") val resultJson: String? = null,
    @ColumnInfo(name = "result_summary") val resultSummary: String? = null,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "attempts") val attempts: Int = 0,
)

enum class HistoryStatus { PENDING, SENDING, DONE, ERROR;
    companion object { fun from(raw: String) = entries.firstOrNull { it.name == raw } ?: ERROR }
}
```

## 3. Статуси і переходи

```
(онлайн, валідна відповідь) ──────────────────────────────► DONE
(мережева помилка + «Зберегти як «Очікує»») ──► PENDING
PENDING / ERROR ──[«Надіслати», claim]──► SENDING
SENDING ──[валідна відповідь]──► DONE
SENDING ──[мережа / помилка backend / неповна відповідь]──► ERROR (запит збережено, можна ще раз)
SENDING ──[застосунок закрито під час надсилання]──► при наступному запуску ERROR «Надсилання перервано»
```

- `DONE` — фінальний і **незмінний**: жодних UPDATE для `DONE`-записів, лише видалення.
- Видаляти можна будь-який запис, крім `SENDING`.

## 4. Що зберігається і що ні (додати в `docs/architecture.md`, розділ «Дані на пристрої»)

**Зберігається** (лише в приватній пам'яті застосунку, `/data/data/<applicationId>/databases/lifebuddy.db`):
опис дня, дата плану, самооцінка втоми, межі дня з налаштувань (у `request_json`), повна відповідь `/api/plan`, час, статус, коротке повідомлення про помилку.

**Не зберігається:**
- відповіді з помилкою backend для нових запитів (HTTP-помилки, `{"error","code"}`) — показуються як раніше, у БД нічого;
- неповні / некоректні відповіді (не розпарсились, порожній розклад, справа без назви чи часу);
- stack trace, тексти винятків, HTTP-заголовки, URL сервера, тіло помилкових відповідей;
- ключ Gemini (він узагалі лише на backend) і будь-які токени;
- погода (не є результатом запиту на план);
- результати `/api/analyze` після ручних правок і самі правки — вони живуть у робочій копії плану (SharedPreferences);
- запити, які користувач **не** зберіг явно як «Очікує».

Видалення: окремий запис (кнопка в деталях) або вся історія (кнопка «Очистити» на екрані історії), обидва з підтвердженням. Видалення історії **не** видаляє робочі плани днів і нагадування.

## 5. DAO

```kotlin
@Dao
interface HistoryDao {
    @Query("SELECT * FROM history_records ORDER BY created_at DESC, id DESC")
    fun observeAll(): Flow<List<HistoryRecordEntity>>

    @Query("SELECT * FROM history_records WHERE id = :id")
    fun observeById(id: Long): Flow<HistoryRecordEntity?>

    @Query("SELECT * FROM history_records WHERE id = :id")
    suspend fun getById(id: Long): HistoryRecordEntity?

    @Insert
    suspend fun insert(record: HistoryRecordEntity): Long

    // Дедуплікація черги: такий самий запит уже чекає
    @Query("SELECT * FROM history_records WHERE status IN ('PENDING','ERROR','SENDING') AND request_json = :requestJson AND plan_date = :planDate LIMIT 1")
    suspend fun findUnsent(requestJson: String, planDate: String): HistoryRecordEntity?

    // Атомарне «захоплення» запису для надсилання. 1 — захоплено, 0 — вже надсилається / не існує / готовий
    @Query("UPDATE history_records SET status = 'SENDING', attempts = attempts + 1, error_message = NULL WHERE id = :id AND status IN ('PENDING','ERROR')")
    suspend fun claimForSending(id: Long): Int

    @Query("UPDATE history_records SET status = 'DONE', result_json = :resultJson, result_summary = :summary, completed_at = :completedAt, error_message = NULL WHERE id = :id AND status = 'SENDING'")
    suspend fun markDone(id: Long, resultJson: String, summary: String, completedAt: Long): Int

    @Query("UPDATE history_records SET status = 'ERROR', error_message = :message WHERE id = :id AND status = 'SENDING'")
    suspend fun markError(id: Long, message: String): Int

    // Викликається один раз під час старту, до будь-яких надсилань
    @Query("UPDATE history_records SET status = 'ERROR', error_message = :message WHERE status = 'SENDING'")
    suspend fun resetInterrupted(message: String): Int

    @Query("DELETE FROM history_records WHERE id = :id AND status != 'SENDING'")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM history_records WHERE status != 'SENDING'")
    suspend fun deleteAll(): Int

    @Query("SELECT COUNT(*) FROM history_records")
    suspend fun count(): Int

    // Обмеження розміру: зберігаємо 100 останніх готових записів
    @Query("DELETE FROM history_records WHERE status = 'DONE' AND id NOT IN (SELECT id FROM history_records WHERE status = 'DONE' ORDER BY created_at DESC, id DESC LIMIT :keep)")
    suspend fun trimDone(keep: Int): Int
}
```

## 6. База даних

- `LifeBuddyDatabase : RoomDatabase`, `version = 1`, `exportSchema = true`, схема в `app/schemas` (аргумент KSP `room.schemaLocation`). Папку `app/schemas` комітити.
- Singleton через `Room.databaseBuilder(context.applicationContext, …, "lifebuddy.db")`.
- **Не** використовувати `fallbackToDestructiveMigration()` — вона непомітно стерла б історію користувача при зміні схеми.
- Залежності: Room (`room-runtime`, `room-ktx`, `room-compiler` через **KSP**). Версію KSP обрати сумісну з версією Kotlin у проєкті (див. `gradle/libs.versions.toml`); рекомендовано Room 2.7.x. Додати через version catalog, якщо проєкт його використовує.

## 7. Репозиторій і допоміжні функції

Пакет `<пакет>.data.history`. Операції БД відокремлені від UI: екрани працюють лише з ViewModel, ViewModel — з `HistoryRepository`.

```kotlin
class HistoryRepository(
    private val dao: HistoryDao,
    private val gson: Gson,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun observeAll(): Flow<List<HistoryRecordEntity>>
    fun observe(id: Long): Flow<HistoryRecordEntity?>
    suspend fun saveCompleted(planDate: String, request: PlanRequestDto, response: PlanResponseDto): Long  // DONE + trimDone(100)
    suspend fun savePending(planDate: String, request: PlanRequestDto): SavePendingResult                 // Created(id) | AlreadyQueued(id)
    suspend fun send(id: Long, call: suspend (PlanRequestDto) -> PlanCallResult): SendOutcome             // Done | Failed(message) | AlreadySending
    suspend fun delete(id: Long): Boolean
    suspend fun clearAll(): Int
    suspend fun recoverInterrupted(): Int   // resetInterrupted("Надсилання перервано. Спробуй ще раз.")
}
```

Назви DTO (`PlanRequestDto`, `PlanResponseDto`) — підставити фактичні з проєкту.

**Класифікація результату виклику API** (якщо в проєкті вже є подібна — використати її, не дублювати):

```kotlin
sealed interface PlanCallResult {
    data class Success(val response: PlanResponseDto) : PlanCallResult
    data object NetworkError : PlanCallResult                                   // IOException: ConnectException, UnknownHost, SocketTimeout
    data class BackendError(val message: String, val code: String?) : PlanCallResult  // HTTP не 2xx; message — поле "error" з backend
    data object InvalidResponse : PlanCallResult                                // JSON не розпарсився / неповна відповідь
}
```

**Валідна (повна) відповідь** — `isCompletePlan(response)`: тіло не null, список справ не null і не порожній, у кожної справи непорожня назва й час початку/кінця у форматі `HH:mm`, початок < кінця. Лише така відповідь стає `DONE`.

**Логіка `send(id)`:**
1. `claimForSending(id) == 0` → `AlreadySending` (нічого не надсилаємо).
2. Прочитати запис, розпарсити `request_json`, викликати API.
3. `Success` + `isCompletePlan` → `markDone`. Інакше `markError`:
   - мережа → «Немає зв'язку з сервером. Спробуй пізніше.»
   - backend → його українське `error` (обрізати до 200 символів), без коду й деталей
   - неповна відповідь → «Сервер повернув неповну відповідь. Спробуй ще раз.»
4. `CancellationException` → у `withContext(NonCancellable)` виконати `markError("Надсилання перервано. Спробуй ще раз.")` і перекинути виняток далі. Будь-який інший виняток → `markError("Не вдалося надіслати запит.")`.

**Короткі представлення:**
- `inputSummary(text)`: пробіли згорнути в один, перші 80 символів, «…» якщо довше.
- `buildResultSummary(response)`: «N справ · M попереджень · мін. енергія X%» з правильними формами (1 справа, 2 справи, 5 справ, 11 справ, 21 справа; попередження — 1 попередження, 5 попереджень). Частину про енергію додавати, лише якщо у відповіді є прогноз.

## 8. Інтеграція з основним сценарієм

- `HistoryRepository` створюється разом з ViewModel (там, де вже створюються API-репозиторій і локальне сховище).
- В `init` ViewModel: `recoverInterrupted()`, потім підписка на `observeAll()`.
- **Успішний онлайн-запит** (вкладка «План»): поточна логіка (показ, збереження робочої копії, нагадування) — **без змін**; після неї `saveCompleted(...)`. Якщо збереження в історію впало — план однаково показаний, Snackbar «Не вдалося зберегти в історію». Основний сценарій не ламається через БД.
- **Помилка backend / неповна відповідь** — показується як раніше, **у БД нічого не пишемо**.
- **Мережева помилка** — картка помилки має кнопки «Повторити» (як було) і **«Зберегти як «Очікує»»** (лише для `NetworkError`). Після збереження: Snackbar «Запит збережено в Історії. Надішли його, коли з'явиться зв'язок.» Якщо такий самий уже в черзі — «Такий запит уже чекає в Історії».
- Відповідь на відкладений запит **не підставляється автоматично** в робочий план дня (там уже може бути новіший план). У деталях `DONE`-запису є кнопка **«Застосувати до дня»**: якщо на цю дату вже є план — AlertDialog «На <дата> вже є план. Замінити його збереженим результатом? Поточні правки буде втрачено.» Застосування йде тим самим шляхом, що й нова відповідь (збереження робочої копії + перепланування нагадувань).

## 9. Інтерфейс

**Нова вкладка «🕘 Історія»** у нижній навігації (5-та).

Список (новіші зверху):
- картка: дата й час створення; «План на: Пн, 08.12»; `inputSummary` (до 2 рядків); для `DONE` — `result_summary`; статус-чип: «Готово» / «Очікує» / «Надсилається» (з індикатором) / «Помилка» + коротке `error_message`;
- для `PENDING` і `ERROR` — кнопка «Надіслати» прямо в картці; під час `SENDING` вона неактивна;
- кнопка «Очистити» вгорі (неактивна при порожній історії) → AlertDialog «Видалити всю історію? Записів: N. Плани днів і нагадування не зміняться. Дію не можна скасувати.» [Скасувати] [Видалити];
- стан завантаження (поки Flow не віддав перше значення) — індикатор;
- порожній стан: «Історія порожня. Опиши свій день на вкладці «План» — кожен успішний план з'явиться тут.»

Деталі (відкриваються натисканням на картку; «Назад» і системна кнопка Back повертають до списку):
- статус; «Створено»; «Результат отримано» (якщо є); «План на»; самопочуття (якщо є); кількість спроб (для відкладених);
- «Твій запит» — повний текст опису дня;
- «Результат» (лише `DONE`): розклад лише для читання (час — назва), попередження, коротко про енергію;
- примітка: «Це збережений результат від <час>. Пізніші правки на вкладці «План» сюди не потрапляють.»;
- кнопки: «Застосувати до дня» (`DONE`), «Надіслати» (`PENDING`/`ERROR`), «Видалити» (не для `SENDING`) з AlertDialog;
- якщо `result_json` не розпарсився — «Не вдалося прочитати збережений результат», без падіння.

## 10. Підвищений рівень — захист від подвійного надсилання

Три рівні захисту:
1. UI: кнопка «Надіслати» неактивна, поки статус `SENDING` (або поки id у множині `sendingIds` у ViewModel).
2. БД: `claimForSending` — атомарний умовний UPDATE; друге натискання отримує 0 і нічого не надсилає.
3. Старт застосунку: «завислі» `SENDING` (застосунок убито під час запиту) → `ERROR` «Надсилання перервано», можна повторити.

Автоматичних повторів немає: після помилки запит чекає наступного ручного натискання.

## 11. Тести

**Unit (JVM, `app/src/test`):**
- `inputSummary`: короткий текст без змін; довгий обрізається з «…»; переноси рядків згортаються.
- `buildResultSummary` + множина: 1/2/5/11/21 справ; без прогнозу енергії.
- `isCompletePlan`: валідна; null; порожній розклад; справа без назви; кінець раніше за початок.
- класифікація помилок: `IOException` → `NetworkError`; HTTP 4xx/5xx з `{"error"}` → `BackendError` з повідомленням; некоректний JSON → `InvalidResponse`.
- `request_json`: серіалізація → десеріалізація дає той самий запит (з `fatigue_level` і без).

**Інструментальні (`app/src/androidTest`, `Room.inMemoryDatabaseBuilder`), запуск `.\gradlew.bat connectedDebugAndroidTest`:**
- порожня БД → порожній список;
- два записи → новіший перший;
- `claimForSending` двічі → 1, потім 0;
- `markDone` не змінює запис, що не в `SENDING`;
- `resetInterrupted` переводить `SENDING` → `ERROR`;
- `deleteById` / `deleteAll` не видаляють `SENDING`;
- `trimDone(100)` лишає 100 найновіших `DONE` і не чіпає `PENDING`;
- `findUnsent` знаходить дублікат; `send` з фейковим `call` (Success / NetworkError / BackendError) дає правильний статус.

**Ручні перевірки (емулятор):**

| № | Сценарій | Очікувано |
|---|---|---|
| T1 | Перший запуск, вкладка «Історія» | Повідомлення про порожню історію, «Очистити» неактивна |
| T2 | Успішний запит | План на «Плані», запис «Готово» в історії |
| T3 | Два різні запити | Кожен запис зі своїм входом і результатом, новіший зверху |
| T4 | Закрити застосунок (force-stop) і відкрити | Записи на місці |
| T5 | Помилка backend (недійсний ключ Gemini) | Помилка на екрані, нового запису немає |
| T6 | Видалити запис → перезапуск | Запис зник і не повернувся |
| T7 | «Очистити» → Скасувати; потім → Видалити | Скасування нічого не змінює; видалення очищає все, плани днів лишились |
| T8 | Сценарій ЛР2–3 | План, правки, аналіз, тиждень, енергія, нагадування, самооцінка — як раніше |
| A1 | Backend зупинено → запит → «Зберегти як «Очікує»» | Запис «Очікує», не «Готово» |
| A2 | Те саме ще раз | «Такий запит уже чекає в Історії», дубліката немає |
| A3 | Backend ще зупинено → «Надіслати» | «Помилка: Немає зв'язку…», запит збережено, кнопка доступна |
| A4 | Backend запущено → «Надіслати» (швидко двічі) | Один `POST /api/plan` у лозі uvicorn; статус «Готово», результат у деталях |
| A5 | Деталі → «Застосувати до дня» | Підтвердження, план з'явився на «Плані» |
| A6 | Запис «Очікує» → перезапуск | Запис і далі «Очікує» |
| A7 (необов'язково) | Force-stop під час «Надсилається» | Після запуску — «Помилка: Надсилання перервано», повтор працює |

## 12. Документація (Етап 4)

- `docs/architecture.md`: компонент «Локальна БД (Room)»; оновлена схема компонентів Android; послідовності (Mermaid): успішний запит → історія; офлайн → «Очікує» → ручне надсилання; діаграма станів запису; розділ «Дані на пристрої» (розділ 4 цієї специфікації); новий інваріант «запис Готово лише з повної відповіді, незмінний».
- `docs/requirements.md`: історії користувача (переглянути історію, відкрити деталі, видалити, відкласти запит без мережі, надіслати пізніше, застосувати збережений план); бізнес-правила BR-14… (D22–D24 у формі правил, ліміт 100, видалення не чіпає плани днів).
- `docs/testing.md`: нові unit та інструментальні тести, команди запуску, таблиця ручних перевірок з фактичними результатами (заповнює студентка), нова кількість тестів.
- `docs/known-limitations.md`: історія лише на одному пристрої; немає автонадсилання при появі мережі; правки плану не потрапляють в історію; ліміт 100 записів; дані не шифруються додатково (захист — приватне сховище застосунку); перевірити `android:allowBackup` у маніфесті й описати, чи потрапляє БД у резервну копію Android.
- `docs/decisions.md`: D20–D24.
- `docs/api-contract.md`: примітка «у ЛР4 контракт не змінювався».
- `docs/ai-instructions.md`: правила — не створювати `DONE` без `isCompletePlan`; не писати в історію тексти винятків; зміна схеми Room лише з міграцією й підвищенням версії.
- `README.md`: функція «Історія», команда інструментальних тестів, кількість тестів.

## 13. Етапи і критерії готовності

| Етап | Що | Готово, коли |
|---|---|---|
| 1 | Залежності, Entity, DAO, Database, Repository, допоміжні функції, класифікація помилок, unit- і інструментальні тести | `gradlew test`, `connectedDebugAndroidTest`, `assembleDebug` зелені; UI не змінено |
| 2 | Інтеграція у ViewModel, збереження після успіху, вкладка «Історія», деталі, видалення, очищення | T1–T8 проходять |
| 3 | Підвищений рівень: «Зберегти як «Очікує»», надсилання, статуси, захист від подвійного надсилання, «Застосувати до дня» | A1–A7 проходять |
| 4 | Документація (розділ 12) | Усі файли оновлено, кількість тестів актуальна |

Після кожного етапу: показати список змінених файлів і результат тестів. Backend не чіпати.

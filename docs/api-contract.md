# API-контракт

Джерело правди — `backend/app/models.py`, а на Android — `data/dto/PlanDto.kt`. Будь-яку зміну вносимо в обидва файли й сюди. Swagger доступний за адресою `http://localhost:8000/docs`.

## GET /health
`200`: `{"status": "ok", "ai_provider": "gemini" | "mock"}`

## POST /api/plan
**Запит (`PlanRequest`)**
| Поле | Тип | Обов'язкове | Правила |
|------|-----|-------------|---------|
| `message` | string | так | після trim не порожнє, ≤ 1000 символів |
| `day_start` | string ГГ:ХХ | ні | примусовий початок дня |
| `day_end` | string ГГ:ХХ | ні | примусовий кінець; `day_start < day_end` |
| `fallback_day_start` | string ГГ:ХХ | ні | підйом з налаштувань, якщо в тексті немає |
| `fallback_day_end` | string ГГ:ХХ | ні | сон з налаштувань |
| `fatigue_level` | int | ні | самооцінка стану 1–5 (`1` — виснажений, `5` — сповнений сил) |

Android зараз надсилає лише `message`, `fallback_day_start` і `fallback_day_end`.

```json
{"message": "Пари з 9 до 14. Купити продукти, прибрати кімнату", "fallback_day_start": "07:00", "fallback_day_end": "23:00"}
```

**Відповідь `200` (`PlanResponse`)**
```json
{
  "day_start": "07:00", "day_end": "23:00",
  "tasks": [{"title": "Пари", "start": "09:00", "end": "14:00", "type": "fixed", "load": "high",
             "category": "study", "compressed": false, "original_duration": null, "overflow": false}],
  "unscheduled": [],
  "warnings": [{"level": "warning", "text": "…"}],
  "energy": [{"time": "07:00", "level": 100}],
  "advice": "…", "provider": "mock", "processing_ms": 3
}
```
- `type`: `fixed | flexible | rest` (`rest` — автоперерва або «Вільний час»).
- `load`: `low | medium | high`.
- `category`: `food, sleep, rest, work, study, chores, commute, hygiene, leisure, free, other`. Невідоме значення перетворюється на `other`.
- Частини розділеної справи мають назви на кшталт `"Прибрати (1/2)"`.
- `overflow: true` — справа стоїть після кінця дня.
- `unscheduled` завжди `[]` (залишено для сумісності).
- `warnings.level`: `info | warning | critical`, відсортовані від critical.
- Якщо справ не знайдено: `tasks: []`, `warnings: []`, `energy: []`, а `advice` пояснює, що написати.

## POST /api/analyze
**Запит (`AnalyzeRequest`):** `day_start` і `day_end` (обов'язкові, ГГ:ХХ), `tasks` — список `ScheduledTask`, максимум 100, `fatigue_level` (необов'язковий int 1–5: `1` — виснажений, `5` — сповнений сил).
**Відповідь `200`:** `{"warnings": [...], "energy": [...]}`

## GET /api/weather?city=Львів
`city`: 2–80 символів.
**Відповідь `200`:** `{"city", "current_temp", "description", "days": [{"date","t_min","t_max","rain_probability","description"}], "tip"}`

## Помилки
Формат: `{"error": "текст українською", "code": "…"}`. У 422 є ще `details: [{"field","message"}]`.

| HTTP | `code` | Коли |
|------|--------|------|
| 422 | `validation_error` | порожнє або задовге повідомлення, неправильний час, `day_start ≥ day_end`, битий JSON |
| 404 | `not_found` | місто не знайдено |
| 503 | `ai_unavailable` | Gemini недоступний, тайм-аут, немає ключа, невалідна відповідь AI |
| 503 | `external_unavailable` | Open-Meteo недоступний |
| 500 | `internal_error` | непередбачена помилка |

Android показує поле `error`, а якщо його немає — текст за HTTP-кодом (`PlanRepository.serverErrorMessage`).

## Правила змін
- Нові поля запиту робимо необов'язковими з дефолтом, щоб старий клієнт не ламався.
- Нові поля відповіді в Kotlin DTO оголошуємо nullable.
- Зміну вносимо разом у `models.py`, `PlanDto.kt`, цей файл, README і тести.

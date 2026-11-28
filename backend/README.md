# LifeBuddy — Backend

FastAPI + Pydantic. AI-компонент: Gemini API (або `mock` на правилах без ключа).

## Запуск

```bash
cd backend
python -m venv .venv
# Windows: .venv\Scripts\activate    macOS/Linux: source .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env        # Windows: copy .env.example .env
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

`--host 0.0.0.0` потрібен, щоб до сервера міг достукатися фізичний телефон у тій самій Wi-Fi мережі.

- Swagger UI: http://localhost:8000/docs
- Перевірка: http://localhost:8000/health

Щоб увімкнути справжній AI, у `.env` вкажіть `AI_PROVIDER=gemini` і `GEMINI_API_KEY` з https://aistudio.google.com/apikey.

## Тести

```bash
pytest -q
```

## API

### `GET /health`
```json
{"status": "ok", "ai_provider": "mock"}
```

### `POST /api/plan`

| Поле | Тип | Обов'язкове | Опис |
|---|---|---|---|
| `message` | string | так | Текст природною мовою, 1–1000 символів |
| `day_start` | string | ні (08:00) | Початок дня, ГГ:ХХ |
| `day_end` | string | ні (22:00) | Кінець дня, ГГ:ХХ, пізніше за `day_start` |

Коректний запит: `examples/valid_request.json`
```bash
curl -X POST http://localhost:8000/api/plan -H "Content-Type: application/json" -d @examples/valid_request.json
```

Відповідь `200`:
```json
{
  "tasks": [
    {"title": "Купити продукти", "start": "08:00", "end": "08:40", "type": "flexible", "load": "low"},
    {"title": "Пари", "start": "09:00", "end": "14:00", "type": "fixed", "load": "high"},
    {"title": "Відпочинок", "start": "14:00", "end": "14:20", "type": "rest", "load": "low"},
    {"title": "Підготуватись до контрольної", "start": "14:20", "end": "16:20", "type": "flexible", "load": "high"},
    {"title": "Відпочинок", "start": "16:20", "end": "16:40", "type": "rest", "load": "low"},
    {"title": "Прибрати кімнату", "start": "16:40", "end": "17:25", "type": "flexible", "load": "medium"}
  ],
  "unscheduled": [],
  "advice": "Додано перерв: 2, щоб не працювати понад 2 години поспіль.",
  "provider": "mock",
  "processing_ms": 0
}
```

Некоректний запит: `examples/invalid_request.json` → `422`:
```json
{"error": "Повідомлення не може бути порожнім", "code": "validation_error",
 "details": [{"field": "message", "message": "Повідомлення не може бути порожнім"}]}
```

| Код | `code` | Коли |
|---|---|---|
| 422 | `validation_error` | Порожнє/відсутнє поле, неправильний час, зламаний JSON |
| 503 | `ai_unavailable` | AI недоступний, немає ключа, таймаут, AI повернув некоректний JSON |
| 500 | `internal_error` | Непередбачена помилка (деталі тільки в лозі сервера) |

## Як працює

1. **AI (`services/ai_extractor.py`)** — Gemini з JSON-схемою витягує задачі: назва, тривалість, fixed/flexible, навантаження, пріоритет. Відповідь AI додатково перевіряється Pydantic.
2. **Планувальник (`services/scheduler.py`)** — детермінований: ставить фіксовані задачі, далі гнучкі за пріоритетом у вільні слоти. Якщо важке навантаження перевищить 2 год поспіль — додає перерву 20 хв. Те, що не вмістилося, — у `unscheduled`.
3. **Mock (`services/mock_extractor.py`)** — запасний режим на ключових словах для роботи без інтернету.

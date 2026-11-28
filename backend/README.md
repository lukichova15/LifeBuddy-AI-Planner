# LifeBuddy — Backend

FastAPI + Pydantic. Повна інструкція із запуску, опис API і приклади — у [README в корені репозиторію](../README.md).

Швидкий старт:

```bash
python -m venv .venv
.venv\Scripts\activate
python -m pip install -r requirements.txt
copy .env.example .env
python -m pytest -q
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

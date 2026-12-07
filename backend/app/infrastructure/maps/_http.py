"""Спільне для публічних серверів OpenStreetMap: не частіше 1 запиту на секунду, кеш, власний User-Agent.

Цього вимагають правила використання Nominatim і демо-серверів OSRM (FOSSGIS).
"""
import asyncio
import time


class Throttle:
    """Пауза між запитами до одного сервера (в межах процесу)."""

    def __init__(self, min_interval: float = 1.0):
        self._min_interval = min_interval
        self._lock = asyncio.Lock()
        self._last = 0.0

    async def wait(self) -> None:
        async with self._lock:
            delay = self._last + self._min_interval - time.monotonic()
            if delay > 0:
                await asyncio.sleep(delay)
            self._last = time.monotonic()


class TTLCache:
    def __init__(self, seconds: float, max_items: int = 500):
        self._seconds = seconds
        self._max = max_items
        self._data: dict = {}

    def get(self, key):
        item = self._data.get(key)
        if item and time.monotonic() - item[0] < self._seconds:
            return item[1]
        return None

    def put(self, key, value) -> None:
        if len(self._data) >= self._max:
            self._data.pop(next(iter(self._data)))
        self._data[key] = (time.monotonic(), value)


def round_up_5(minutes: float) -> int:
    """Час дороги округлюємо вгору до 5 хв, мінімум 5: план не повинен обіцяти «дорогу за 2 хв»."""
    m = max(5, int(-(-minutes // 5) * 5))
    return min(m, 240)

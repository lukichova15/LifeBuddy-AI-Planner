"""Налаштування логування в одному місці. Деталі помилок пишуться лише сюди, не користувачу."""
import logging

LOGGER_NAME = "lifebuddy"


def setup_logging() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")


def get_logger() -> logging.Logger:
    return logging.getLogger(LOGGER_NAME)

"""Welcome email copy stays within what VylexAI may say about BSAI (VYLEX-35)."""

from __future__ import annotations

import re

from app.core.email import WELCOME_HTML

FORBIDDEN = [
    r"\btoken", r"\bcoin", r"currenc", r"hard cap", r"fixed[- ]supply", r"21[,.]?000[,.]?000",
    r"redeem", r"decentrali[sz]", r"\bearn", r"\bprofit", r"\bincome", r"guarantee",
]


def _text() -> str:
    return re.sub(r"<[^>]+>", " ", WELCOME_HTML)


def test_welcome_email_has_no_forbidden_claims() -> None:
    text = _text().lower()
    found = [p for p in FORBIDDEN if re.search(p, text)]
    assert not found, found


def test_welcome_email_says_what_bsai_is_and_what_to_do_next() -> None:
    text = " ".join(_text().split())
    assert "BSAI, our contributor credit" in text
    assert "Payouts are planned after the beta" in text
    assert "SEPA bank transfer or PayPal" in text
    assert "charging and on Wi-Fi" in text
    assert "distributed network" in text

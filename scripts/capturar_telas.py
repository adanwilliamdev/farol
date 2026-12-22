"""Gera os prints do README com a aplicação no ar (use uma conta de demonstração).

pip install playwright && playwright install chromium
FAROL_EMAIL=demo@exemplo.com FAROL_SENHA=... python scripts/capturar_telas.py
"""
import os
from playwright.sync_api import sync_playwright

URL = os.getenv("FAROL_URL", "http://localhost:8080")

with sync_playwright() as p:
    page = p.chromium.launch().new_page(viewport={"width": 1280, "height": 800})
    for rota, nome, pronto in (("/login", "login", "vaadin-login-form"), ("/register", "cadastro", "vaadin-password-field")):
        page.goto(URL + rota)
        page.wait_for_selector(pronto)
        page.wait_for_timeout(1000)
        page.screenshot(path=f"docs/telas/{nome}.png")
    page.goto(URL + "/login")
    page.get_by_label("E-mail").fill(os.environ["FAROL_EMAIL"])
    page.get_by_label("Senha", exact=True).fill(os.environ["FAROL_SENHA"])
    page.keyboard.press("Enter")
    page.wait_for_selector(".farol-hero")
    page.wait_for_timeout(1500)
    page.screenshot(path="docs/telas/painel.png", full_page=True)

#!/usr/bin/env python3
"""Gera docs/telas/{login,cadastro,painel}.png a partir de uma instância em execução.

Uso: python scripts/capturar_telas.py [http://localhost:8080]
Cria uma conta de demonstração nova a cada execução; use só em ambiente local.
"""
import pathlib
import secrets
import sys

from playwright.sync_api import sync_playwright

BASE = (sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8080").rstrip("/")
OUT = pathlib.Path(__file__).resolve().parent.parent / "docs" / "telas"
MONITORES = [("Site principal", "https://example.com"), ("DNS", "dns://example.com")]


def atualizar_readme():
    """Insere as capturas geradas entre os marcadores do README."""
    readme = OUT.parent.parent / "README.md"
    inicio, fim = "<!-- telas-app:inicio -->", "<!-- telas-app:fim -->"
    texto = readme.read_text(encoding="utf-8")
    if inicio not in texto or fim not in texto:
        print("Marcadores não encontrados no README; nada foi inserido.")
        return
    bloco = "".join(
        f"### {titulo}\n\n![{titulo}](docs/telas/{nome}.png)\n\n"
        for nome, titulo in (("painel", "Painel"), ("login", "Login"), ("cadastro", "Cadastro"))
    )
    antes, resto = texto.split(inicio, 1)
    depois = resto.split(fim, 1)[1]
    readme.write_text(f"{antes}{inicio}\n{bloco}{fim}{depois}", encoding="utf-8")


def ok(response):
    if not response.ok:
        sys.exit(f"Falha em {response.url}: {response.status} {response.text()}")
    return response


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    email = f"demo-{secrets.token_hex(4)}@example.com"
    senha = secrets.token_urlsafe(16)
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={"width": 1280, "height": 800})

        for rota, nome in (("login", "login"), ("register", "cadastro")):
            page.goto(f"{BASE}/{rota}")
            page.locator("vaadin-button").first.wait_for()
            page.screenshot(path=OUT / f"{nome}.png")

        api = page.context.request
        conta = {"email": email, "password": senha}
        ok(api.post(f"{BASE}/api/v1/auth/register", data=conta))
        token = ok(api.post(f"{BASE}/api/v1/auth/login", data=conta)).json()["access_token"]
        auth = {"Authorization": f"Bearer {token}"}
        for nome, url in MONITORES:
            ok(api.post(f"{BASE}/api/v1/monitors", data={"name": nome, "url": url}, headers=auth))

        page.goto(f"{BASE}/login")
        page.locator('input[name="username"]').fill(email)
        page.locator('input[name="password"]').fill(senha)
        page.get_by_role("button", name="Entrar").click()
        page.get_by_text("Site principal").wait_for()
        page.wait_for_timeout(15_000)  # espera a primeira checagem
        page.screenshot(path=OUT / "painel.png", full_page=True)
        browser.close()
    atualizar_readme()
    print(f"Capturas salvas em {OUT}")


if __name__ == "__main__":
    main()

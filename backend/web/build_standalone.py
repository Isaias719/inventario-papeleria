"""
Genera Libretita_DB_Web.html: versión autocontenida en un solo archivo .html
para abrir directamente en Windows (Edge/Chrome) sin servidor local ni .exe.
"""
import base64
import re
from pathlib import Path

WEB_DIR = Path(__file__).resolve().parent


def strip_exports(js: str) -> str:
    return re.sub(r"^export\s+(?=(?:const|let|var|async\s+function|function|class)\b)", "", js, flags=re.MULTILINE)


def strip_imports(js: str) -> str:
    return re.sub(r'^import\s+[\s\S]*?from\s+["\'][^"\']+["\'];\s*', "", js, flags=re.MULTILINE)


def main():
    html = (WEB_DIR / "index.html").read_text(encoding="utf-8")
    css = (WEB_DIR / "styles.css").read_text(encoding="utf-8")
    api_js = strip_exports((WEB_DIR / "js" / "api.js").read_text(encoding="utf-8"))
    scanner_js = strip_exports((WEB_DIR / "js" / "scanner.js").read_text(encoding="utf-8"))
    app_js = strip_imports((WEB_DIR / "js" / "app.js").read_text(encoding="utf-8"))

    icon_b64 = base64.b64encode((WEB_DIR / "icon.png").read_bytes()).decode("ascii")
    icon_data_uri = f"data:image/png;base64,{icon_b64}"

    # Reemplazar icono, quitar manifest, inyectar CSS
    html = html.replace('href="/web/icon.png"', f'href="{icon_data_uri}"')
    html = re.sub(r'\s*<link rel="manifest" href="/web/manifest\.json" />\r?\n', "\n", html)
    html = html.replace(
        '<link rel="stylesheet" href="/web/styles.css" />',
        f"<style>\n{css}\n  </style>",
    )

    # Unificar JS en un solo script clásico (compatible con file:// en Windows)
    bundle = "\n\n".join([
        "// === api.js ===",
        api_js,
        "// === scanner.js ===",
        scanner_js,
        "// === app.js ===",
        app_js,
    ])
    # Evitar que un literal "</script>" dentro de strings rompa la etiqueta HTML
    bundle = bundle.replace("</script>", "<\\/script>")

    html = html.replace(
        '<script type="module" src="/web/js/app.js"></script>',
        f"<script>\n(function () {{\n{bundle}\n}})();\n  </script>",
    )

    out_path = WEB_DIR / "Libretita_DB_Web.html"
    out_path.write_text(html, encoding="utf-8")
    print(f"Generado {out_path} ({out_path.stat().st_size} bytes)")


if __name__ == "__main__":
    main()

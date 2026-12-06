"""Render the P5 Markdown draft as a paginated review copy.

Run with: uv run --no-project --with reportlab python scripts/export_p5_pdf.py
"""

from __future__ import annotations

import html
import re
from pathlib import Path

from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import BaseDocTemplate, Frame, KeepTogether, PageTemplate, Paragraph, Spacer, Table, TableStyle


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "P5_AI_ENGINEERING_REPORT.md"
OUTPUT = ROOT / "output" / "pdf" / "P5_AI_ENGINEERING_REPORT.pdf"
PAGE_WIDTH, PAGE_HEIGHT = A4
MARGIN = 45
CONTENT_WIDTH = PAGE_WIDTH - 2 * MARGIN


def register_fonts() -> None:
    fonts = Path("C:/Windows/Fonts")
    pdfmetrics.registerFont(TTFont("Arial", str(fonts / "arial.ttf")))
    pdfmetrics.registerFont(TTFont("Arial-Bold", str(fonts / "arialbd.ttf")))
    pdfmetrics.registerFontFamily("Arial", normal="Arial", bold="Arial-Bold")


def inline(value: str) -> str:
    value = re.sub(r"\[([^]]+)\]\([^)]+\)", r"\1", value)
    value = html.escape(value)
    value = re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", value)
    value = re.sub(r"`([^`]+)`", r"<font name='Arial-Bold'>\1</font>", value)
    return value


def page_footer(canvas, document) -> None:
    canvas.saveState()
    canvas.setStrokeColor(colors.HexColor("#CBD5E1"))
    canvas.line(MARGIN, 35, PAGE_WIDTH - MARGIN, 35)
    canvas.setFont("Arial", 8)
    canvas.setFillColor(colors.HexColor("#475569"))
    canvas.drawString(MARGIN, 23, "OnlineEducationPlatform | P5 AI Engineering review draft")
    canvas.drawRightString(PAGE_WIDTH - MARGIN, 23, str(document.page))
    canvas.restoreState()


def render() -> None:
    register_fonts()
    styles = {
        "title": ParagraphStyle("title", fontName="Arial-Bold", fontSize=18,
                                leading=22, textColor=colors.HexColor("#0F172A"),
                                spaceAfter=13),
        "heading": ParagraphStyle("heading", fontName="Arial-Bold", fontSize=12,
                                  leading=16, textColor=colors.HexColor("#1E3A8A"),
                                  spaceBefore=9, spaceAfter=5, keepWithNext=True),
        "body": ParagraphStyle("body", fontName="Arial", fontSize=8.7,
                               leading=12.5, textColor=colors.HexColor("#1F2937"),
                               spaceAfter=5),
        "cell": ParagraphStyle("cell", fontName="Arial", fontSize=7.3,
                               leading=10, textColor=colors.HexColor("#1F2937")),
        "headcell": ParagraphStyle("headcell", fontName="Arial-Bold", fontSize=7.3,
                                   leading=10, textColor=colors.white),
    }
    story = []
    paragraph = []
    table_lines = []

    def flush_paragraph() -> None:
        if paragraph:
            story.append(Paragraph(inline(" ".join(paragraph)), styles["body"]))
            paragraph.clear()

    def flush_table() -> None:
        if not table_lines:
            return
        rows = [[cell.strip() for cell in line.strip().strip("|").split("|")]
                for line in table_lines]
        table_lines.clear()
        rows = [rows[0]] + rows[2:]
        column_count = len(rows[0])
        if column_count == 6:
            weights = [1.5, .48, .58, .58, .8, 1.65]
        elif column_count == 5:
            weights = [1.55, .6, .68, .85, 1.7]
        elif column_count == 4:
            weights = [1.65, .8, .8, 1.6]
        else:
            weights = [1] * column_count
        widths = [CONTENT_WIDTH * weight / sum(weights) for weight in weights]
        cells = [[Paragraph(inline(cell), styles["headcell"] if index == 0
                            else styles["cell"]) for cell in row]
                 for index, row in enumerate(rows)]
        table = Table(cells, colWidths=widths, repeatRows=1, hAlign="LEFT")
        table.setStyle(TableStyle([
            ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#1E3A8A")),
            ("ROWBACKGROUNDS", (0, 1), (-1, -1),
             [colors.white, colors.HexColor("#F1F5F9")]),
            ("VALIGN", (0, 0), (-1, -1), "TOP"),
            ("LEFTPADDING", (0, 0), (-1, -1), 5),
            ("RIGHTPADDING", (0, 0), (-1, -1), 5),
            ("TOPPADDING", (0, 0), (-1, -1), 5),
            ("BOTTOMPADDING", (0, 0), (-1, -1), 5),
            ("LINEBELOW", (0, -1), (-1, -1), .5, colors.HexColor("#CBD5E1")),
        ]))
        story.extend([KeepTogether([table]), Spacer(1, 6)])

    for line in SOURCE.read_text(encoding="utf-8").splitlines():
        stripped = line.strip()
        if stripped.startswith("|"):
            flush_paragraph()
            table_lines.append(stripped)
            continue
        flush_table()
        if not stripped:
            flush_paragraph()
        elif stripped.startswith("# "):
            flush_paragraph()
            story.append(Paragraph(inline(stripped[2:]), styles["title"]))
        elif stripped.startswith("## "):
            flush_paragraph()
            story.append(Paragraph(inline(stripped[3:]), styles["heading"]))
        else:
            paragraph.append(stripped)
    flush_table()
    flush_paragraph()

    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    document = BaseDocTemplate(str(OUTPUT), pagesize=A4,
                               leftMargin=MARGIN, rightMargin=MARGIN,
                               topMargin=47, bottomMargin=48,
                               title="P5 AI Engineering - AI Tutor evidence report")
    frame = Frame(MARGIN, 48, CONTENT_WIDTH, PAGE_HEIGHT - 95,
                  leftPadding=0, rightPadding=0, topPadding=0, bottomPadding=0)
    document.addPageTemplates(PageTemplate(id="report", frames=[frame], onPage=page_footer))
    document.build(story)
    print(OUTPUT)


if __name__ == "__main__":
    render()

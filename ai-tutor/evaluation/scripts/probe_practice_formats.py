"""Offline live-provider probe for course-grounded practice formats and continuation."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
from hashlib import sha256
import json
from pathlib import Path
import re
import sys
from types import SimpleNamespace

import httpx

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT), str(ROOT / "src")]
from evaluation.scripts.run_evaluation import (
    load_corpus, make_chunks, setup_env, source_passages,
)
from oep_ai_tutor.chat.routes import (
    _instructions, _normalize_citation_markers, _prompt, _validated_practice_answer,
)
from oep_ai_tutor.generation.provider import GenerationMessage, generation_provider_from_env


def run(output: Path):
    setup_env()
    manifest = ROOT / "evaluation/corpus/manifest.json"
    _, documents = load_corpus(manifest)
    corpus = [(doc_id, doc.metadata["course_id"], source_passages(doc))
              for doc_id, doc in documents.items()]
    chunks = [chunk for chunk in make_chunks(corpus, 3000, 300)
              if chunk["course_id"] == "data-structures-algorithms"][:20]
    evidence = [SimpleNamespace(source_title=documents[item["document_id"]].metadata["title"],
                                page_number=item["page"], heading=item["heading"],
                                json_path=None, text=item["text"])
                for item in chunks]
    if len(evidence) != 20:
        raise ValueError("Need twenty DSA passages")
    scenarios = [
        ("mcq10", "Tạo 10 câu trắc nghiệm ôn tập về khóa học", "generate", []),
        ("open10", "Tạo 10 câu tự luận ôn tập về khóa học", "generate", []),
        ("mixed10", "Tạo 10 câu trắc nghiệm và tự luận ôn tập về khóa học", "generate", []),
        ("mixed100_first", "Tạo 100 câu trắc nghiệm và tự luận ôn tập về khóa học",
         "generate", []),
    ]
    output.parent.mkdir(parents=True, exist_ok=True)
    saved = ([json.loads(line) for line in output.read_text(encoding="utf-8").splitlines()]
             if output.exists() else [])
    done = {row["scenario"] for row in saved}
    with httpx.Client(timeout=90) as client:
        provider = generation_provider_from_env(client)
        provider.max_output_tokens = max(provider.max_output_tokens, 2048)
        with output.open("a", encoding="utf-8") as handle:
            for name, question, mode, history in scenarios:
                if name in done:
                    continue
                result = provider.generate(_instructions(mode, question, history),
                                           [GenerationMessage("user", _prompt(question, evidence))])
                answer = _normalize_citation_markers(result.text)
                checked = _validated_practice_answer(answer, question, history, mode)
                citations = [int(value) for value in re.findall(r"\[(\d+)\]", answer)]
                row = {"scenario": name, "request": question, "answer": answer,
                       "valid_format": checked != "INSUFFICIENT_EVIDENCE",
                       "valid_citations": bool(citations) and
                                          all(1 <= citation <= len(evidence)
                                              for citation in citations),
                       "input_tokens": result.input_tokens,
                       "output_tokens": result.output_tokens,
                       "model": result.model}
                handle.write(json.dumps(row, ensure_ascii=False) + "\n")
                handle.flush()
                saved.append(row)
                print(f"{name}: valid={row['valid_format']} citations={row['valid_citations']} "
                      f"output_tokens={row['output_tokens']}", flush=True)
            first = next(row for row in saved if row["scenario"] == "mixed100_first")
            if "mixed100_next" not in {row["scenario"] for row in saved} and first["valid_format"]:
                history = [GenerationMessage("assistant", first["answer"])]
                previous = re.findall(r"(?m)^\d+\.\s+(.+)$", first["answer"])
                result = provider.generate(
                    _instructions("continue", "tiếp", history, previous),
                    history + [GenerationMessage("user", _prompt("tiếp", evidence, previous))])
                answer = _normalize_citation_markers(result.text)
                checked = _validated_practice_answer(answer, "tiếp", history,
                                                     "continue", previous)
                citations = [int(value) for value in re.findall(r"\[(\d+)\]", answer)]
                row = {"scenario": "mixed100_next", "request": "tiếp", "answer": answer,
                       "valid_format": checked != "INSUFFICIENT_EVIDENCE",
                       "valid_citations": bool(citations) and
                                          all(1 <= citation <= len(evidence)
                                              for citation in citations),
                       "input_tokens": result.input_tokens,
                       "output_tokens": result.output_tokens,
                       "model": result.model}
                handle.write(json.dumps(row, ensure_ascii=False) + "\n")
                handle.flush()
                saved.append(row)
                print(f"mixed100_next: valid={row['valid_format']} "
                      f"citations={row['valid_citations']} output_tokens={row['output_tokens']}",
                      flush=True)
    return {"created_at": datetime.now(timezone.utc).isoformat(),
            "corpus_sha256": sha256(manifest.read_bytes()).hexdigest(),
            "source_chunks": len(evidence), "scenarios": len(saved),
            "valid_format": sum(row["valid_format"] for row in saved),
            "valid_citations": sum(row["valid_citations"] for row in saved),
            "output_tokens": [row["output_tokens"] for row in saved],
            "limits": "Offline one-course DeepSeek probe, not public chat or human review of "
                      "question correctness; continuation reuses the same 20 passages."}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(run(args.output), ensure_ascii=False))


if __name__ == "__main__":
    main()

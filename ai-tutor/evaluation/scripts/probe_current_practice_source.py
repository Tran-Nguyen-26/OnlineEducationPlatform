"""Record model output for one current local practice source, outside public chat."""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
from types import SimpleNamespace
from uuid import UUID

import httpx
import psycopg

from oep_ai_tutor.chat.routes import (_instructions, _normalize_citation_markers,
                                      _prompt, _validated_practice_answer)
from oep_ai_tutor.generation.provider import GenerationMessage, generation_provider_from_env


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--content-id", type=UUID, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--repeat", type=int, default=3)
    args = parser.parse_args()
    with psycopg.connect(os.environ["AI_TUTOR_DATABASE_URL"]) as connection:
        rows = connection.execute(
            "SELECT revision.source_title, chunk.chunk_text, chunk.page_number, "
            "chunk.heading, chunk.json_path FROM ai_tutor.ai_source_revisions AS revision "
            "JOIN ai_tutor.ai_source_chunks AS chunk ON chunk.source_revision_id = revision.id "
            "WHERE revision.content_id = %s AND revision.state = 'READY' "
            "ORDER BY chunk.chunk_index", (args.content_id,)).fetchall()
    if not rows:
        raise RuntimeError("No current READY chunks")
    evidence = [SimpleNamespace(source_title=row[0], text=row[1], page_number=row[2],
                                heading=row[3], json_path=row[4]) for row in rows]
    question = "Tạo 2 câu trắc nghiệm ôn tập từ tài liệu khóa học này."
    results = []
    with httpx.Client(timeout=35) as client:
        provider = generation_provider_from_env(client)
        provider.max_output_tokens = max(provider.max_output_tokens, 2048)
        for attempt in range(args.repeat):
            result = provider.generate(_instructions("generate", question),
                                       [GenerationMessage("user", _prompt(question, evidence))])
            answer = _normalize_citation_markers(result.text)
            valid = _validated_practice_answer(answer, question, [], "generate") != \
                    "INSUFFICIENT_EVIDENCE"
            results.append({"attempt": attempt + 1, "valid": valid,
                            "input_tokens": result.input_tokens,
                            "output_tokens": result.output_tokens, "answer": answer})
            print(f"attempt={attempt + 1} valid={valid} output_tokens={result.output_tokens}",
                  flush=True)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text("\n".join(json.dumps(row, ensure_ascii=False) for row in results) + "\n",
                           encoding="utf-8")


if __name__ == "__main__":
    main()

"""Try a course-grounded practice exercise and feedback through the public Gateway."""

from __future__ import annotations

import json
import os
import re
from uuid import uuid4

import httpx


COURSE_ID = "4f92cca6-e288-4a15-b824-46854f35c902"


def main() -> None:
    with httpx.Client(base_url=os.getenv("OEP_GATEWAY_URL", "http://127.0.0.1:8080"),
                      timeout=120, trust_env=False) as client:
        login = client.post("/api/auth/login", json={
            "email": os.getenv("AI_TUTOR_SMOKE_EMAIL", "hs01@oep.demo"),
            "password": os.getenv("AI_TUTOR_SMOKE_PASSWORD", "Demo@12345"),
        })
        login.raise_for_status()
        client.headers["Authorization"] = "Bearer " + login.json()["accessToken"]
        root = f"/api/courses/{COURSE_ID}/ai"
        created = client.post(root + "/conversations", json={
            "title": "Luyện tập trong hội thoại với AI Tutor",
        })
        created.raise_for_status()
        conversation_id = created.json()["id"]
        print("conversation_id", conversation_id, flush=True)
        messages = []
        count = int(os.getenv("AI_TUTOR_SMOKE_COUNT", "10"))
        prompts = [f"Hãy tạo {count} câu hỏi ôn tập về nội dung bài học #12 trong khóa học này. Tôi sẽ trả lời ngay trong hội thoại."]
        only_generate = os.getenv("AI_TUTOR_SMOKE_ONLY_GENERATE") == "1"
        if only_generate:
            pass
        elif count <= 10:
            prompts += ["Câu 1: Em chưa biết trả lời. Hãy giải thích câu 1 và dẫn nguồn bài học.",
                        "Hãy tạo cho tôi bài tập về lịch sử La Mã."]
        else:
            prompts += ["tiếp"] * ((count - 1) // 10)
        for text in prompts:
            for attempt in range(1, 6 if count > 10 else 2):
                response = client.post(
                    root + f"/conversations/{conversation_id}/messages",
                    headers={"Idempotency-Key": str(uuid4())}, json={"message": text})
                response.raise_for_status()
                assistant = response.json()["assistant_message"]
                numbered = len(re.findall(r"(?m)^\d+[.]\s", assistant["content"]))
                valid = (assistant["answer_status"] == "ANSWERED" and numbered == 10
                         and len({c["lesson_id"] for c in assistant["citations"]}) == 1)
                if count <= 10 or valid:
                    break
                print("retry", attempt, assistant["answer_status"], flush=True)
            else:
                raise RuntimeError(f"Conversation {conversation_id}: batch failed after retries")
            messages.append({
                "status": assistant["answer_status"],
                "content": assistant["content"],
                "numbered_questions": numbered,
                "sources": [{"course_lesson_id": c["lesson_id"],
                             "title": c["source_title"]}
                            for c in assistant["citations"]],
            })
        if count > 10:
            for message in messages:
                message["content"] = message["content"][:600]
        print(json.dumps({"conversation_id": conversation_id, "messages": messages},
                         ensure_ascii=True, indent=2))


if __name__ == "__main__":
    main()

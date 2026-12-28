#!/usr/bin/env python3
"""
JetsoBanana 24/7 Cloud Auto-Review Worker (GitHub Actions + Gemini Vision).

Runs at 08:30 / 13:30 / 18:30 / 23:30 HKT (00:30 / 05:30 / 10:30 / 15:30 UTC):
1. Fetches all PENDING deals via GET /api/review/queue.
2. Applies deterministic guardrails (auto-delete expired or imageless deals).
3. Visually audits each remaining deal's actual Cloudinary poster image against
   its text fields using Gemini Vision, catching hallucinated models/dishes/prices,
   non-discount promos, and internal date markers.
4. Approves valid deals, fixes & approves minor defects, or deletes invalid deals.
5. Writes deduplicated FIX feedback to /api/review/feedback for Od (Muse).
6. On the 18:30 HKT run (or FORCE_SOCIAL=true), drafts a concise HK Cantonese
   "今日最抵 3 大著數" Threads/Facebook post appended to the Discord #alerts report.
"""

from __future__ import annotations

import base64
import datetime
import json
import os
import re
import sys
import urllib.error
import urllib.request
from typing import Any

BASE_URL = os.environ.get("SITE_BASE_URL", "https://jetsobanana.com").rstrip("/")
REVIEW_API_KEY = os.environ.get("REVIEW_API_KEY", "").strip()
GEMINI_API_KEY = os.environ.get("GEMINI_API_KEY", "").strip()
OPENROUTER_API_KEY = os.environ.get("OPENROUTER_API_KEY", "").strip()
FORCE_SOCIAL = os.environ.get("FORCE_SOCIAL", "false").strip().lower() == "true"
DRY_RUN = os.environ.get("DRY_RUN", "false").strip().lower() == "true"

HK_TZ = datetime.timezone(datetime.timedelta(hours=8))
GEMINI_MODELS = ("gemini-2.5-flash", "gemini-2.0-flash")
OPENROUTER_VISION_MODELS = (
    "google/gemma-4-31b-it:free",
    "google/gemma-4-26b-a4b-it:free",
    "nvidia/nemotron-3.5-super-vl:free",
)
ALLOWED_PATCH_FIELDS = {
    "title",
    "merchant",
    "category",
    "promoPeriod",
    "endDate",
    "description",
    "terms",
    "sourceName",
    "sourceUrl",
}
VALID_CATEGORIES = {"supermarket", "dining", "warehouse", "others"}
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def http_json(
    method: str,
    url: str,
    headers: dict[str, str] | None = None,
    payload: dict[str, Any] | None = None,
    timeout: int = 40,
) -> dict[str, Any]:
    req_headers = {
        "Accept": "application/json",
        "User-Agent": "JetsoBanana-AutoReview/1.0",
    }
    if headers:
        req_headers.update(headers)
    data = None
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        req_headers["Content-Type"] = "application/json; charset=utf-8"
    req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = resp.read().decode("utf-8")
        if not raw.strip():
            return {}
        try:
            return json.loads(raw)
        except json.JSONDecodeError as e:
            raise RuntimeError(f"Non-JSON HTTP {resp.status} from {url}: {raw[:240]!r}") from e


def parse_llm_json(text: str) -> dict[str, Any]:
    s = (text or "").strip()
    if s.startswith("```"):
        s = re.sub(r"^```(?:json)?\s*|\s*```$", "", s, flags=re.S).strip()
    try:
        return json.loads(s)
    except json.JSONDecodeError:
        m = re.search(r"\{.*\}", s, flags=re.S)
        if m:
            return json.loads(m.group(0))
        raise RuntimeError(f"LLM returned non-JSON text: {s[:240]!r}")


def review_api(
    method: str, path: str, payload: dict[str, Any] | None = None
) -> dict[str, Any]:
    return http_json(
        method,
        f"{BASE_URL}/api/review{path}",
        headers={"X-Review-Key": REVIEW_API_KEY},
        payload=payload,
    )


def download_image(url: str) -> tuple[str, str]:
    req = urllib.request.Request(
        url,
        headers={"User-Agent": "JetsoBanana-AutoReview/1.0"},
        method="GET",
    )
    with urllib.request.urlopen(req, timeout=25) as resp:
        content_type = (resp.headers.get("Content-Type") or "image/jpeg").split(";")[0].strip().lower()
        if content_type not in {"image/jpeg", "image/png", "image/webp", "image/gif"}:
            content_type = "image/jpeg"
        raw = resp.read(8 * 1024 * 1024)
        if not raw:
            raise ValueError("Empty image response")
        return content_type, base64.b64encode(raw).decode("ascii")


def call_gemini_json(parts: list[dict[str, Any]]) -> dict[str, Any]:
    last_err: Exception | None = None
    for model in GEMINI_MODELS:
        url = (
            f"https://generativelanguage.googleapis.com/v1beta/models/"
            f"{model}:generateContent?key={GEMINI_API_KEY}"
        )
        body = {
            "contents": [{"role": "user", "parts": parts}],
            "generationConfig": {
                "responseMimeType": "application/json",
                "temperature": 0.1,
            },
        }
        try:
            resp = http_json("POST", url, payload=body, timeout=60)
            candidates = resp.get("candidates") or []
            if not candidates:
                raise RuntimeError(f"No candidates returned from {model}")
            text_parts = candidates[0].get("content", {}).get("parts") or []
            text = "".join(p.get("text", "") for p in text_parts).strip()
            return parse_llm_json(text)
        except urllib.error.HTTPError as e:
            err_body = ""
            try:
                err_body = e.read().decode("utf-8", errors="replace")[:300]
            except Exception:
                pass
            last_err = RuntimeError(f"Gemini {model} HTTP {e.code}: {err_body}")
            if e.code in (404, 429, 500, 503):
                continue
            raise last_err
        except Exception as e:
            last_err = e
            continue
    raise last_err or RuntimeError("All Gemini models failed")


def call_openrouter_json(
    prompt: str, image_mime: str | None = None, image_b64: str | None = None
) -> dict[str, Any]:
    url = "https://openrouter.ai/api/v1/chat/completions"
    if image_mime and image_b64:
        content: Any = [
            {"type": "text", "text": prompt},
            {
                "type": "image_url",
                "image_url": {"url": f"data:{image_mime};base64,{image_b64}"},
            },
        ]
    else:
        content = prompt

    last_err: Exception | None = None
    for model in OPENROUTER_VISION_MODELS:
        body = {
            "model": model,
            "messages": [{"role": "user", "content": content}],
            "temperature": 0.1,
            "max_tokens": 4096,
            "reasoning": {"effort": "low"},
        }
        try:
            resp = http_json(
                "POST",
                url,
                headers={
                    "Authorization": f"Bearer {OPENROUTER_API_KEY}",
                    "HTTP-Referer": BASE_URL,
                    "X-Title": "JetsoBanana Auto-Review",
                },
                payload=body,
                timeout=90,
            )
            choices = resp.get("choices") or []
            if not choices:
                raise RuntimeError(f"No choices returned from OpenRouter {model}: {str(resp)[:200]}")
            msg = choices[0].get("message") or {}
            raw_text = msg.get("content")
            if isinstance(raw_text, list):
                raw_text = "".join(
                    str(part.get("text", "")) for part in raw_text if isinstance(part, dict)
                )
            text = (raw_text or "").strip()
            if not text:
                raise RuntimeError(f"Empty content from {model} (finish_reason={choices[0].get('finish_reason')})")
            print(f"OpenRouter model succeeded: {model}")
            return parse_llm_json(text)
        except urllib.error.HTTPError as e:
            err_body = ""
            try:
                err_body = e.read().decode("utf-8", errors="replace")[:300]
            except Exception:
                pass
            last_err = RuntimeError(f"OpenRouter {model} HTTP {e.code}: {err_body}")
            print(f"Model {model} failed: {last_err}", file=sys.stderr)
            if e.code in (400, 404, 429, 500, 502, 503):
                continue
            raise last_err
        except Exception as e:
            last_err = e
            print(f"Model {model} failed: {e}", file=sys.stderr)
            continue
    raise last_err or RuntimeError("All OpenRouter free vision models failed")


def call_llm_json(
    prompt: str, image_mime: str | None = None, image_b64: str | None = None
) -> dict[str, Any]:
    if GEMINI_API_KEY:
        parts: list[dict[str, Any]] = []
        if image_mime and image_b64:
            parts.append({"inlineData": {"mimeType": image_mime, "data": image_b64}})
        parts.append({"text": prompt})
        return call_gemini_json(parts)
    if OPENROUTER_API_KEY:
        return call_openrouter_json(prompt, image_mime=image_mime, image_b64=image_b64)
    raise RuntimeError("Neither GEMINI_API_KEY nor OPENROUTER_API_KEY is configured")
def audit_deal_with_vision(deal: dict[str, Any], today_hk: str) -> dict[str, Any]:
    mime_type, img_b64 = download_image(deal["imageUrl"])
    prompt = f"""你係香港著數網 JetsoBanana 嘅嚴格資料審核員（QA）。今日香港日期係 {today_hk}。
請仔細對照呢張商戶官方海報原圖同下面嘅文字草稿，判斷應該：
- "approve"（圖文準確、係真優惠、格式企理，直接批核上架）
- "update_and_approve"（係真優惠，但有型號／菜式／價錢／日期寫錯、漏寫關鍵內容、空泛標題、錯商戶名、或者殘留「原帖於 YYYY-MM-DD 發佈／帖文發佈於」內部字眼；請喺 patch 寫出修正後欄位再批核）
- "delete"（已經過期、純正價新品無任何折扣優惠、常規服務介紹無折扣、嚴重爛圖／無關圖，或者明顯已過時節日正價推廣例如過咗 12 月 27 日仲係聖誕禮物正價推介）

嚴格標準：
1. 品牌、產品型號、菜式名稱、價錢、原價、折數同日期必須 100% 忠於海報原圖，嚴禁憑記憶估型號或菜式！海報睇唔清就只寫泛稱。
2. 標題格式：「商戶【具體貨品或活動 + 關鍵價錢／折數】」（例如：麥當勞【$46四道菜套餐 12月28至31日限定】）。唔好保留空泛標題。
3. 標準商戶名必須用：惠康、百佳、優品360、OK便利店、7-Eleven、萬寧、屈臣氏、759阿信屋、AEON、麥當勞、KFC、大家樂、大快活、美心 MX、必勝客、實惠、宜家、JHC 日本城、豐澤、迪卡儂、UNIQLO。
4. promoPeriod 同 description 唔可以出現「原帖於 YYYY-MM-DD 發佈」或「帖文發佈於」等內部標記；如無明確截止日，promoPeriod 寫「期間限定」或「門市有售，售完即止」。
5. description 保持自然香港廣東話（用 <p>...</p> 包裝，簡潔精準，頭 100 字講清平咗咩、幾錢同有效期）。
6. 如果原稿有明顯 AI 幻覺（例如寫錯型號／菜式／價錢）或違反規則（例如寫入內部日期標記、提交純廣告），請喺 feedback_for_od 用 1 句簡潔廣東話講明點錯法，方便入貨 AI 下輪改善；如果原稿已經好準，feedback_for_od 留空字串 ""。

待審草稿 JSON：
{json.dumps({
    "id": deal.get("id"),
    "title": deal.get("title"),
    "merchant": deal.get("merchant"),
    "category": deal.get("category"),
    "promoPeriod": deal.get("promoPeriod"),
    "endDate": deal.get("endDate"),
    "description": deal.get("description"),
    "terms": deal.get("terms"),
    "sourceName": deal.get("sourceName"),
}, ensure_ascii=False, indent=2)}

請只輸出 JSON（唔要任何額外文字）：
{{
  "action": "approve" | "update_and_approve" | "delete",
  "reason": "15-40字廣東話原因",
  "patch": {{}},
  "feedback_for_od": ""
}}"""

    return call_llm_json(prompt, image_mime=mime_type, image_b64=img_b64)


def sanitize_patch(raw_patch: Any) -> dict[str, Any]:
    if not isinstance(raw_patch, dict):
        return {}
    clean: dict[str, Any] = {}
    for k, v in raw_patch.items():
        if k not in ALLOWED_PATCH_FIELDS or v is None:
            continue
        val = str(v).strip()
        if k == "category" and val not in VALID_CATEGORIES:
            continue
        if k == "endDate":
            if val == "":
                clean[k] = ""
            elif DATE_RE.match(val):
                clean[k] = val
            continue
        if k == "title" and not val:
            continue
        clean[k] = val
    return clean


def generate_social_draft(deals: list[dict[str, Any]], today_hk: str) -> str:
    if not deals:
        return ""
    sample = [
        {
            "id": d.get("id"),
            "merchant": d.get("merchant"),
            "title": d.get("title"),
            "promoPeriod": d.get("promoPeriod"),
            "endDate": d.get("endDate"),
            "url": f"{BASE_URL}/discount/{d.get('id')}",
        }
        for d in deals[:15]
        if not d.get("expired") and d.get("imageUrl")
    ]
    if not sample:
        return ""

    prompt = f"""今日係 {today_hk}。從以下 JetsoBanana 過去 24 小時上架嘅香港優惠入面，揀出最抵、最貼地、香港人最想 share 嘅最多 3 則，寫成一段自然地道香港廣東話嘅 Threads／Facebook 著數群組短帖草稿。
要求：
- 語氣自然貼地，唔好有誇張 AI 罐頭味（唔好用「震驚」「重磅來襲」「家人們」）。
- 每則 1 行講清重點價錢／折扣，下一行或尾段附上完整連結（必須用返提供嘅 url，唔好改 ID）。
- 總字數控制在 260 字內。

候選優惠：
{json.dumps(sample, ensure_ascii=False, indent=2)}

請只輸出 JSON：
{{"post": "完整可直接複製發佈嘅短帖文字"}}"""
    res = call_llm_json(prompt)
    return str(res.get("post", "")).strip()


def post_dedup_feedback(notes: list[str], today_hk: str) -> bool:
    if not notes:
        return False
    try:
        existing = review_api("GET", "/feedback")
        existing_text = "\n".join(
            str(item.get("message", "")) for item in (existing.get("items") or [])
        )
    except Exception:
        existing_text = ""

    fresh_notes = [n for n in notes if n and n not in existing_text]
    if not fresh_notes:
        return False

    body_msg = (
        f"【{today_hk} 雲端自動審核回饋（致 Od）】\n"
        + "\n".join(f"• {n}" for n in fresh_notes[:6])
    )
    if not DRY_RUN:
        review_api(
            "POST",
            "/feedback",
            payload={
                "severity": "FIX",
                "merchant": "全部",
                "message": body_msg,
            },
        )
    return True


def main() -> int:
    if not REVIEW_API_KEY:
        print("ERROR: REVIEW_API_KEY is not configured.", file=sys.stderr)
        return 1
    if not GEMINI_API_KEY and not OPENROUTER_API_KEY:
        print("ERROR: Neither GEMINI_API_KEY nor OPENROUTER_API_KEY is configured.", file=sys.stderr)
        return 1

    provider = "Gemini API" if GEMINI_API_KEY else "OpenRouter Free Vision (google/gemma-4-31b-it:free)"
    print(f"Using vision QA provider: {provider}")

    now_hk = datetime.datetime.now(HK_TZ)
    today_hk = now_hk.strftime("%Y-%m-%d")
    is_evening_social = FORCE_SOCIAL or (now_hk.hour == 18)

    queue_data = review_api("GET", "/queue?hours=6")
    pending = queue_data.get("pending") or []
    print(f"[{now_hk.strftime('%Y-%m-%d %H:%M HKT')}] Pending deals: {len(pending)}")

    approved_lines: list[str] = []
    fixed_lines: list[str] = []
    deleted_lines: list[str] = []
    error_lines: list[str] = []
    od_feedback_notes: list[str] = []

    for deal in pending:
        deal_id = deal["id"]
        title = deal.get("title") or f"#{deal_id}"
        merchant = deal.get("merchant") or ""

        # Deterministic guardrail 1: already expired
        if deal.get("expired"):
            if not DRY_RUN:
                review_api("DELETE", f"/{deal_id}")
            deleted_lines.append(f"#{deal_id} {merchant}（已過期）")
            continue

        # Deterministic guardrail 2: missing cover image
        if not (deal.get("imageUrl") or "").strip():
            if not DRY_RUN:
                review_api("DELETE", f"/{deal_id}")
            deleted_lines.append(f"#{deal_id} {merchant}（無封面圖）")
            od_feedback_notes.append(f"#{deal_id} {merchant} 無封面圖已刪除，請勿提交 imageUrl 留空嘅草稿。")
            continue

        # Gemini Vision audit against actual poster image
        try:
            verdict = audit_deal_with_vision(deal, today_hk)
        except Exception as e:
            print(f"Audit failed for #{deal_id}: {e}", file=sys.stderr)
            error_lines.append(f"#{deal_id} {merchant}（暫留待審，下輪重試）")
            continue

        action = str(verdict.get("action", "")).strip().lower()
        reason = str(verdict.get("reason", "")).strip()
        fb_note = str(verdict.get("feedback_for_od", "")).strip()
        if fb_note:
            od_feedback_notes.append(f"#{deal_id} {merchant}：{fb_note}")

        if action == "delete":
            if not DRY_RUN:
                review_api("DELETE", f"/{deal_id}")
            deleted_lines.append(f"#{deal_id} {merchant}（{reason or '不符合優惠標準'}）")
        elif action == "update_and_approve":
            patch = sanitize_patch(verdict.get("patch"))
            if not DRY_RUN:
                if patch:
                    review_api("PUT", f"/{deal_id}", payload=patch)
                review_api("POST", f"/{deal_id}/approve")
            fixed_lines.append(f"#{deal_id} {merchant}（{reason or '已依海報修正並上架'}）")
        elif action == "approve":
            if not DRY_RUN:
                review_api("POST", f"/{deal_id}/approve")
            approved_lines.append(f"#{deal_id} {title}")
        else:
            error_lines.append(f"#{deal_id} {merchant}（未明結果 {action!r}，暫留待審）")

    feedback_posted = False
    if od_feedback_notes:
        try:
            feedback_posted = post_dedup_feedback(od_feedback_notes, today_hk)
        except Exception as e:
            print(f"Failed posting Od feedback: {e}", file=sys.stderr)

    social_draft = ""
    if is_evening_social:
        try:
            recent24 = review_api("GET", "/queue?hours=24")
            candidates = recent24.get("recentPublished") or []
            social_draft = generate_social_draft(candidates, today_hk)
        except Exception as e:
            print(f"Failed generating social draft: {e}", file=sys.stderr)

    # Refresh counts after actions
    try:
        after_counts = review_api("GET", "/queue?hours=1").get("counts") or {}
    except Exception:
        after_counts = queue_data.get("counts") or {}

    did_anything = bool(
        approved_lines or fixed_lines or deleted_lines or error_lines or social_draft
    )
    if not did_anything:
        print("No pending deals to review and not evening social slot. Exiting silently.")
        return 0

    lines = [f"✅ [JetsoBanana 雲端自動審核報告｜{now_hk.strftime('%m/%d %H:%M HKT')}]"]
    if approved_lines:
        lines.append(f"• 直接批核上架（{len(approved_lines)} 筆）：" + "、".join(approved_lines))
    if fixed_lines:
        lines.append(f"• 睇圖修正後批核（{len(fixed_lines)} 筆）：" + "、".join(fixed_lines))
    if deleted_lines:
        lines.append(f"• 拒絕刪除（{len(deleted_lines)} 筆）：" + "、".join(deleted_lines))
    if error_lines:
        lines.append(f"• 暫留待審（{len(error_lines)} 筆）：" + "、".join(error_lines))
    if feedback_posted:
        lines.append("• 已自動寫入新回饋至 /daybuy-hq/feedback 通知 Od")
    lines.append(
        f"目前全站：公開中 {after_counts.get('published', '?')} / "
        f"待審 {after_counts.get('pending', '?')} / 無封面圖 {after_counts.get('noImg', '?')}"
    )
    if social_draft:
        lines.append("\n📱 今日精選 3 大著數（Threads / FB 可直接複製）：\n" + social_draft)

    summary = "\n".join(lines)
    print(summary)

    if not DRY_RUN:
        review_api("POST", "/notify", payload={"message": summary})
    return 0


if __name__ == "__main__":
    sys.exit(main())

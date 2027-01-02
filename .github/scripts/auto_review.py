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
import time
import urllib.error
import urllib.request
from typing import Any

BASE_URL = os.environ.get("SITE_BASE_URL", "https://jetsobanana.com").rstrip("/")
REVIEW_API_KEY = os.environ.get("REVIEW_API_KEY", "").strip()
GEMINI_API_KEY = os.environ.get("GEMINI_API_KEY", "").strip()
OPENROUTER_API_KEY = os.environ.get("OPENROUTER_API_KEY", "").strip()
TELEGRAM_BOT_TOKEN = os.environ.get("TELEGRAM_BOT_TOKEN", "").strip()
TELEGRAM_CHAT_ID = os.environ.get("TELEGRAM_CHAT_ID", "").strip()
FORCE_SOCIAL = os.environ.get("FORCE_SOCIAL", "false").strip().lower() == "true"
DRY_RUN = os.environ.get("DRY_RUN", "false").strip().lower() == "true"

HK_TZ = datetime.timezone(datetime.timedelta(hours=8))
PREFERRED_GEMINI_MODELS = (
    "gemini-3.8-flash",
    "gemini-3.5-flash",
    "gemini-3.0-flash",
    "gemini-2.5-flash",
    "gemini-flash-latest",
)
_discovered_gemini_models: list[str] | None = None
_sticky_gemini_model: str | None = None
_dead_gemini_models: set[str] = set()
PREFERRED_OPENROUTER_VISION_MODELS = (
    "google/gemma-4-31b-it:free",
    "google/gemma-4-26b-a4b-it:free",
    "nvidia/nemotron-3.5-super-vl:free",
    "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
    "particle-ai/particle-1:free",
    "openrouter/free",
)
PREFERRED_OPENROUTER_TEXT_MODELS = (
    "openrouter/free",
    "z-ai/glm-5.3:free",
    "nvidia/nemotron-3.5-lightning:free",
    "nvidia/nemotron-3-ultra-550b-a55b:free",
    "google/gemma-4-31b-it:free",
    "google/gemma-4-26b-a4b-it:free",
    "prime-intellect/intellect-4:free",
    "recursive/flint-v1.1:free",
)
_discovered_vision_models: list[str] | None = None
_discovered_text_models: list[str] | None = None
_sticky_vision_model: str | None = None
_sticky_text_model: str | None = None
_dead_vision_models: set[str] = set()
_dead_text_models: set[str] = set()
MAX_RUNTIME_SECONDS = 450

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
INTERNAL_MARKER_RES = (
    re.compile(r"[（(]\s*(?:(?:帖文發佈於|原帖於)\s*\d{4}[-/年]\d{1,2}[-/月]\d{1,2}[^）)]*|\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?\s*原帖[^）)]*)[）)]\s*"),
    re.compile(r"(?:<br\s*/?>|\s)*(?:帖文發佈於|原帖於)\s*\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?\s*(?:發佈)?[。.,，\s]*"),
)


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


def strip_internal_markers(text: str) -> str:
    if not text:
        return text
    cleaned = text
    for pattern in INTERNAL_MARKER_RES:
        cleaned = pattern.sub("", cleaned)
    return cleaned.strip()


def cloudinary_vision_url(url: str) -> str:
    # Resize huge posters on Cloudinary CDN for faster, safer vision inference
    if "res.cloudinary.com/" in url and "/image/upload/" in url and "/image/upload/w_" not in url:
        return url.replace("/image/upload/", "/image/upload/w_1200,c_limit,q_auto:good,f_jpg/", 1)
    return url


def download_image(url: str) -> tuple[str, str]:
    candidates = [cloudinary_vision_url(url)]
    if candidates[0] != url:
        candidates.append(url)
    last_err: Exception | None = None
    for target_url in candidates:
        try:
            req = urllib.request.Request(
                target_url,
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
        except Exception as e:
            last_err = e
            continue
    raise last_err or ValueError("Image download failed")


def discover_gemini_models() -> list[str]:
    global _discovered_gemini_models
    if _discovered_gemini_models is not None:
        return list(_discovered_gemini_models)

    live_flash: list[str] = []
    live_other: list[str] = []
    skip_tokens = ("embedding", "imagen", "veo", "tts", "audio", "aqa", "robotics", "computer-use", "deep-research", "learnlm", "gemma")
    try:
        url = f"https://generativelanguage.googleapis.com/v1beta/models?key={GEMINI_API_KEY}&pageSize=100"
        catalog = http_json("GET", url, timeout=15)
        for item in catalog.get("models") or []:
            methods = item.get("supportedGenerationMethods") or []
            if "generateContent" not in methods:
                continue
            raw_name = str(item.get("name") or "").strip()
            mid = raw_name[7:] if raw_name.startswith("models/") else raw_name
            lower = mid.lower()
            if not lower.startswith("gemini-") or any(tok in lower for tok in skip_tokens):
                continue
            if "flash" in lower:
                live_flash.append(mid)
            else:
                live_other.append(mid)
    except Exception as e:
        print(f"Gemini model discovery failed (using static defaults): {e}", file=sys.stderr)

    def version_key(name: str) -> tuple[int, float, int]:
        m = re.search(r"gemini-(\d+(?:\.\d+)?)", name.lower())
        ver = float(m.group(1)) if m else 0.0
        is_lite = 0 if "lite" in name.lower() else 1
        is_preview = 0 if ("preview" in name.lower() or "exp" in name.lower()) else 1
        return (is_lite, ver, is_preview)

    live_flash.sort(key=version_key, reverse=True)
    live_other.sort(key=version_key, reverse=True)

    seen: set[str] = set()
    out: list[str] = []
    live_set = set(live_flash) | set(live_other)
    for m in PREFERRED_GEMINI_MODELS:
        if (not live_set or m in live_set) and m not in seen:
            out.append(m)
            seen.add(m)
    for m in live_flash + live_other[:2]:
        if m not in seen:
            out.append(m)
            seen.add(m)

    _discovered_gemini_models = out or list(PREFERRED_GEMINI_MODELS)
    print(f"Gemini live model pool ready ({len(_discovered_gemini_models)}): {', '.join(_discovered_gemini_models[:6])}")
    return list(_discovered_gemini_models)


def call_gemini_json(parts: list[dict[str, Any]]) -> dict[str, Any]:
    global _sticky_gemini_model
    candidates = [m for m in discover_gemini_models() if m not in _dead_gemini_models]
    if not candidates:
        candidates = discover_gemini_models()[:2]
    if _sticky_gemini_model and _sticky_gemini_model in candidates:
        candidates = [_sticky_gemini_model] + [m for m in candidates if m != _sticky_gemini_model]

    last_err: Exception | None = None
    for model in candidates:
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
            resp = http_json("POST", url, payload=body, timeout=45)
            candidates_resp = resp.get("candidates") or []
            if not candidates_resp:
                raise RuntimeError(f"No candidates returned from {model}")
            text_parts = candidates_resp[0].get("content", {}).get("parts") or []
            text = "".join(p.get("text", "") for p in text_parts).strip()
            parsed = parse_llm_json(text)
            _sticky_gemini_model = model
            print(f"Gemini model succeeded: {model}")
            return parsed
        except urllib.error.HTTPError as e:
            err_body = ""
            try:
                err_body = e.read().decode("utf-8", errors="replace")[:300]
            except Exception:
                pass
            last_err = RuntimeError(f"Gemini {model} HTTP {e.code}: {err_body}")
            print(f"Gemini model {model} failed: {last_err}", file=sys.stderr)
            if e.code in (400, 404):
                _dead_gemini_models.add(model)
                continue
            if e.code in (429, 500, 503):
                _dead_gemini_models.add(model)
                time.sleep(0.5)
                continue
            raise last_err
        except Exception as e:
            last_err = e
            print(f"Gemini model {model} failed: {e}", file=sys.stderr)
            continue
    raise last_err or RuntimeError("All Gemini models failed")


def discover_openrouter_models() -> tuple[list[str], list[str]]:
    global _discovered_vision_models, _discovered_text_models
    if _discovered_vision_models is not None and _discovered_text_models is not None:
        return list(_discovered_vision_models), list(_discovered_text_models)

    vision_live: list[str] = []
    text_live: list[str] = []
    try:
        catalog = http_json("GET", "https://openrouter.ai/api/v1/models", timeout=15)
        for item in catalog.get("data") or []:
            mid = str(item.get("id") or "").strip()
            if not mid or mid.startswith("~"):
                continue
            if not (mid.endswith(":free") or mid == "openrouter/free"):
                continue
            arch = item.get("architecture") or {}
            modalities = [str(x).lower() for x in (arch.get("input_modalities") or [])]
            if "image" in modalities:
                vision_live.append(mid)
            if "text" in modalities or not modalities:
                text_live.append(mid)
    except Exception as e:
        print(f"OpenRouter catalog discovery failed (using static defaults): {e}", file=sys.stderr)

    def merge_order(preferred: tuple[str, ...], live: list[str]) -> list[str]:
        seen: set[str] = set()
        out: list[str] = []
        # Keep preferred models that are live (or all preferred if discovery failed)
        live_set = set(live)
        for m in preferred:
            if (not live_set or m in live_set) and m not in seen:
                out.append(m)
                seen.add(m)
        for m in live:
            if m not in seen:
                out.append(m)
                seen.add(m)
        return out

    _discovered_vision_models = merge_order(PREFERRED_OPENROUTER_VISION_MODELS, vision_live)
    _discovered_text_models = merge_order(PREFERRED_OPENROUTER_TEXT_MODELS, text_live)
    print(
        f"OpenRouter free pool ready: {len(_discovered_vision_models)} vision, "
        f"{len(_discovered_text_models)} text"
    )
    return list(_discovered_vision_models), list(_discovered_text_models)


def call_openrouter_json(
    prompt: str, image_mime: str | None = None, image_b64: str | None = None
) -> dict[str, Any]:
    global _sticky_vision_model, _sticky_text_model
    url = "https://openrouter.ai/api/v1/chat/completions"
    is_vision = bool(image_mime and image_b64)
    if is_vision:
        content: Any = [
            {"type": "text", "text": prompt},
            {
                "type": "image_url",
                "image_url": {"url": f"data:{image_mime};base64,{image_b64}"},
            },
        ]
    else:
        content = prompt

    vision_pool, text_pool = discover_openrouter_models()
    candidates = vision_pool if is_vision else text_pool
    dead_pool = _dead_vision_models if is_vision else _dead_text_models
    live_candidates = [m for m in candidates if m not in dead_pool]
    if not live_candidates:
        # All models failed earlier in this run; only try the top 2 quickly in case limits cleared
        live_candidates = candidates[:2]
    sticky = _sticky_vision_model if is_vision else _sticky_text_model
    if sticky and sticky in live_candidates:
        live_candidates = [sticky] + [m for m in live_candidates if m != sticky]

    last_err: Exception | None = None
    for model in live_candidates:
        body: dict[str, Any] = {
            "model": model,
            "messages": [{"role": "user", "content": content}],
            "temperature": 0.1,
            "max_tokens": 4096,
        }
        if model != "openrouter/free":
            body["reasoning"] = {"effort": "low"}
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
                timeout=35,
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
                raise RuntimeError(
                    f"Empty content from {model} (finish_reason={choices[0].get('finish_reason')})"
                )
            parsed = parse_llm_json(text)
            if is_vision:
                _sticky_vision_model = model
            else:
                _sticky_text_model = model
            print(f"OpenRouter {'vision' if is_vision else 'text'} model succeeded: {model}")
            return parsed
        except urllib.error.HTTPError as e:
            err_body = ""
            try:
                err_body = e.read().decode("utf-8", errors="replace")[:300]
            except Exception:
                pass
            last_err = RuntimeError(f"OpenRouter {model} HTTP {e.code}: {err_body}")
            print(f"Model {model} failed: {last_err}", file=sys.stderr)
            if e.code in (400, 404, 429, 500, 502, 503):
                dead_pool.add(model)
                if e.code in (429, 502, 503):
                    time.sleep(0.5)
                continue
            raise last_err
        except Exception as e:
            last_err = e
            print(f"Model {model} failed: {e}", file=sys.stderr)
            if "Empty content" in str(e) or "timed out" in str(e).lower():
                dead_pool.add(model)
            continue

    raise last_err or RuntimeError("All OpenRouter free models failed")


def call_llm_json(
    prompt: str, image_mime: str | None = None, image_b64: str | None = None
) -> dict[str, Any]:
    gemini_err: Exception | None = None
    if GEMINI_API_KEY:
        parts: list[dict[str, Any]] = []
        if image_mime and image_b64:
            parts.append({"inlineData": {"mimeType": image_mime, "data": image_b64}})
        parts.append({"text": prompt})
        try:
            return call_gemini_json(parts)
        except Exception as e:
            gemini_err = e
            if OPENROUTER_API_KEY:
                print(f"Gemini failed ({e}); falling back to OpenRouter vision/text pool...", file=sys.stderr)
            else:
                raise
    if OPENROUTER_API_KEY:
        return call_openrouter_json(prompt, image_mime=image_mime, image_b64=image_b64)
    raise gemini_err or RuntimeError("Neither GEMINI_API_KEY nor OPENROUTER_API_KEY is configured")
def audit_deal_text_fallback(deal: dict[str, Any], today_hk: str) -> dict[str, Any]:
    prompt = f"""你係香港著數網 JetsoBanana 嘅嚴格資料審核員（純文字備援 QA，封面圖已確認正常可讀取但視覺模型暫時限流）。今日香港日期係 {today_hk}。
請審核下面呢筆待審優惠草稿，判斷應該：
- "approve"（非常肯定係真實、未過期、無複雜型號價目表風險、商戶名同標題格式企理、無內部日期標記）
- "update_and_approve"（明顯係真實簡單優惠，但商戶名唔標準、分類錯、或 description/promoPeriod 殘留「原帖於 YYYY-MM-DD 發佈／帖文發佈於」內部字眼）
- "defer"（涉及複雜電器型號、多款菜式價錢表、或無明確截止日期且無法確認海報細節——暫留待審，等下輪視覺模型核對原圖，寧缺勿濫！）
- "delete"（已經過期、純正價新品無任何折扣／贈品／會員價優惠、常規服務介紹無折扣，或明顯過時節日推廣例如過咗聖誕仲係聖誕禮物／聖誕大餐或 12.12 雙十二）

嚴格標準：
1. 標準商戶名必須用：惠康、百佳、優品360、OK便利店、7-Eleven、萬寧、屈臣氏、759阿信屋、AEON、Don Don Donki、一田、HKTVmall、麥當勞、KFC、大家樂、大快活、美心 MX、必勝客、譚仔三哥、譚仔雲南米線、Starbucks、吉野家、實惠、宜家、JHC 日本城、豐澤、百老匯、迪卡儂、UNIQLO。
2. 標題格式：「商戶【具體貨品或活動 + 關鍵價錢／折數】」。唔好憑空改動數字或型號，只修正格式或內部字眼。
3. promoPeriod 同 description 唔可以出現「原帖於 YYYY-MM-DD 發佈」或「帖文發佈於」等內部標記；如無明確截止日，promoPeriod 寫「期間限定」。
4. 如果原稿有違反規則（例如寫入內部日期標記、提交純廣告），請喺 feedback_for_od 用 1 句簡潔廣東話講明；如果原稿已經準確，feedback_for_od 留空字串 ""。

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
  "action": "approve" | "update_and_approve" | "defer" | "delete",
  "reason": "15-40字廣東話原因",
  "patch": {{}},
  "feedback_for_od": ""
}}"""
    verdict = call_llm_json(prompt)
    verdict["_mode"] = "text_fallback"
    return verdict


def audit_deal_with_vision(
    deal: dict[str, Any], today_hk: str, overrepresented_note: str = ""
) -> dict[str, Any]:
    mime_type, img_b64 = download_image(deal["imageUrl"])
    quota_rule = (
        f"\n7. 配額收緊提醒：{overrepresented_note} 只批核有明確抵買價錢／大折扣嘅焦點優惠，一般常規推廣或低吸引度帖文直接 delete。\n"
        if overrepresented_note
        else "\n"
    )
    prompt = f"""你係香港著數網 JetsoBanana 嘅嚴格資料審核員（QA）。今日香港日期係 {today_hk}。
請仔細對照呢張商戶官方海報原圖同下面嘅文字草稿，判斷應該：
- "approve"（圖文準確、係真優惠、格式企理，直接批核上架）
- "update_and_approve"（係真優惠，但有型號／菜式／價錢／日期寫錯、漏寫關鍵內容、空泛標題、錯商戶名、或者殘留「原帖於 YYYY-MM-DD 發佈／帖文發佈於」內部字眼；請喺 patch 寫出修正後欄位再批核）
- "delete"（已經過期、純正價新品無任何折扣優惠、常規服務介紹無折扣、嚴重爛圖／無關圖，或者明顯已過時節日正價推廣例如過咗 12 月 27 日仲係聖誕禮物正價推介）

嚴格標準：
1. 品牌、產品型號、菜式名稱、價錢、原價、折數同日期必須 100% 忠於海報原圖，嚴禁憑記憶估型號或菜式！海報睇唔清就只寫泛稱。
2. 標題格式：「商戶【具體貨品或活動 + 關鍵價錢／折數】」（例如：麥當勞【$46四道菜套餐 12月28至31日限定】）。唔好保留空泛標題。
3. 標準商戶名必須用：惠康、百佳、優品360、OK便利店、7-Eleven、萬寧、屈臣氏、759阿信屋、AEON、Don Don Donki、一田、HKTVmall、麥當勞、KFC、大家樂、大快活、美心 MX、必勝客、譚仔三哥、譚仔雲南米線、Starbucks、吉野家、實惠、宜家、JHC 日本城、豐澤、百老匯、迪卡儂、UNIQLO。
4. promoPeriod 同 description 唔可以出現「原帖於 YYYY-MM-DD 發佈」或「帖文發佈於」等內部標記；如無明確截止日，promoPeriod 寫「期間限定」或「門市有售，售完即止」。
5. description 保持自然香港廣東話（用 <p>...</p> 包裝，簡潔精準，頭 100 字講清平咗咩、幾錢同有效期）。
6. 如果原稿有明顯 AI 幻覺（例如寫錯型號／菜式／價錢）或違反規則（例如寫入內部日期標記、提交純廣告），請喺 feedback_for_od 用 1 句簡潔廣東話講明點錯法，方便入貨 AI 下輪改善；如果原稿已經好準，feedback_for_od 留空字串 ""。{quota_rule}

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

    try:
        verdict = call_llm_json(prompt, image_mime=mime_type, image_b64=img_b64)
        verdict["_mode"] = "vision"
        return verdict
    except Exception as vision_err:
        print(
            f"All vision models failed for #{deal.get('id')} ({vision_err}); "
            "strict vision-only policy: deferring instead of blind text approval.",
            file=sys.stderr,
        )
        return {
            "action": "defer",
            "reason": "視覺模型暫時限流，未核對海報原圖絕不盲批（暫留待審）",
            "patch": {},
            "feedback_for_od": "",
            "_mode": "vision_unavailable",
        }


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


def publish_telegram_post(text: str) -> bool:
    if not TELEGRAM_BOT_TOKEN or not TELEGRAM_CHAT_ID or not text.strip():
        return False
    url = f"https://api.telegram.org/bot{TELEGRAM_BOT_TOKEN}/sendMessage"
    payload = {
        "chat_id": TELEGRAM_CHAT_ID,
        "text": text.strip(),
        "disable_web_page_preview": False,
    }
    resp = http_json("POST", url, payload=payload, timeout=25)
    return bool(resp.get("ok"))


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

    provider = "Gemini API" if GEMINI_API_KEY else "OpenRouter Dynamic Free Vision + Text Fallback"
    print(f"Using QA provider: {provider}")

    now_hk = datetime.datetime.now(HK_TZ)
    today_hk = now_hk.strftime("%Y-%m-%d")
    is_evening_social = FORCE_SOCIAL or (18 <= now_hk.hour <= 19)

    queue_data = review_api("GET", "/queue?hours=6")
    pending = queue_data.get("pending") or []
    coverage = queue_data.get("coverage") or {}
    overrepresented_map = {
        str(item.get("merchant") or ""): item
        for item in (coverage.get("overrepresented") or [])
        if item.get("merchant")
    }
    print(f"[{now_hk.strftime('%Y-%m-%d %H:%M HKT')}] Pending deals: {len(pending)}")

    approved_lines: list[str] = []
    fixed_lines: list[str] = []
    deleted_lines: list[str] = []
    error_lines: list[str] = []
    od_feedback_notes: list[str] = []
    run_started = time.monotonic()

    for deal in pending:
        if time.monotonic() - run_started > MAX_RUNTIME_SECONDS:
            print("Approaching job time budget; leaving remaining pending deals for next slot.", file=sys.stderr)
            error_lines.append(f"#{deal['id']} {deal.get('merchant') or ''}（本輪超時預算，下輪續審）")
            break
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
        over_info = overrepresented_map.get(merchant)
        over_note = (
            f"{merchant} 現時全站已有 {over_info.get('count')} 則（佔 {over_info.get('sharePercent')}%），已高於配額上限。"
            if over_info
            else ""
        )
        try:
            verdict = audit_deal_with_vision(deal, today_hk, overrepresented_note=over_note)
        except Exception as e:
            print(f"Audit failed for #{deal_id}: {e}", file=sys.stderr)
            error_lines.append(f"#{deal_id} {merchant}（暫留待審，下輪重試）")
            continue

        action = str(verdict.get("action", "")).strip().lower()
        reason = str(verdict.get("reason", "")).strip()
        mode_tag = "｜純文字備援" if verdict.get("_mode") == "text_fallback" else ""
        fb_note = str(verdict.get("feedback_for_od", "")).strip()
        if fb_note:
            od_feedback_notes.append(f"#{deal_id} {merchant}：{fb_note}")

        # Deterministic safety cleanup: strip internal date markers even if LLM chose "approve"
        orig_desc = str(deal.get("description") or "")
        cleaned_desc = strip_internal_markers(orig_desc)
        orig_period = str(deal.get("promoPeriod") or "")
        cleaned_period = strip_internal_markers(orig_period)

        if action == "delete":
            if not DRY_RUN:
                review_api("DELETE", f"/{deal_id}")
            deleted_lines.append(f"#{deal_id} {merchant}（{reason or '不符合優惠標準'}{mode_tag}）")
        elif action == "defer":
            error_lines.append(f"#{deal_id} {merchant}（{reason or '等待下輪視覺核對海報'}{mode_tag}）")
        elif action in ("update_and_approve", "approve"):
            patch = sanitize_patch(verdict.get("patch")) if action == "update_and_approve" else {}
            if "description" in patch:
                patch["description"] = strip_internal_markers(patch["description"])
            elif cleaned_desc != orig_desc:
                patch["description"] = cleaned_desc
            if "promoPeriod" in patch:
                patch["promoPeriod"] = strip_internal_markers(patch["promoPeriod"]) or "期間限定"
            elif cleaned_period != orig_period:
                patch["promoPeriod"] = cleaned_period or "期間限定"

            if not DRY_RUN:
                if patch:
                    review_api("PUT", f"/{deal_id}", payload=patch)
                review_api("POST", f"/{deal_id}/approve")

            if patch:
                fixed_lines.append(f"#{deal_id} {merchant}（{reason or '已自動修正並上架'}{mode_tag}）")
            else:
                approved_lines.append(f"#{deal_id} {title}{f'（純文字備援）' if mode_tag else ''}")
        else:
            error_lines.append(f"#{deal_id} {merchant}（未明結果 {action!r}，暫留待審）")

    feedback_posted = False
    if od_feedback_notes:
        try:
            feedback_posted = post_dedup_feedback(od_feedback_notes, today_hk)
        except Exception as e:
            print(f"Failed posting Od feedback: {e}", file=sys.stderr)

    social_draft = ""
    telegram_sent = False
    if is_evening_social:
        try:
            recent24 = review_api("GET", "/queue?hours=24")
            candidates = recent24.get("recentPublished") or []
            social_draft = generate_social_draft(candidates, today_hk)
            if social_draft and TELEGRAM_BOT_TOKEN and TELEGRAM_CHAT_ID and not DRY_RUN:
                try:
                    telegram_sent = publish_telegram_post(social_draft)
                except Exception as tg_err:
                    print(f"Failed publishing to Telegram channel: {tg_err}", file=sys.stderr)
        except Exception as e:
            print(f"Failed generating social draft: {e}", file=sys.stderr)

    # Refresh counts & coverage after actions
    try:
        after_q = review_api("GET", "/queue?hours=1")
        after_counts = after_q.get("counts") or {}
        after_coverage = after_q.get("coverage") or coverage
    except Exception:
        after_counts = queue_data.get("counts") or {}
        after_coverage = coverage

    missing_tier1 = after_coverage.get("missingTier1") or []
    overrepresented_after = after_coverage.get("overrepresented") or []
    if is_evening_social and missing_tier1:
        over_str = "、".join(f"{x['merchant']}({x['count']})" for x in overrepresented_after)
        restock_note = (
            f"【每日商戶補貨提醒】第一梯隊商戶目前 0 則公開優惠：{'、'.join(missing_tier1)}，"
            "請下輪優先補齊；"
            + (
                f"同時收緊佔比偏高商戶配額（{over_str}）。"
                if over_str
                else "請維持各商戶貨量均衡。"
            )
        )
        try:
            if post_dedup_feedback([restock_note], today_hk):
                feedback_posted = True
        except Exception as e:
            print(f"Failed posting Tier-1 coverage feedback: {e}", file=sys.stderr)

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
    if missing_tier1 or overrepresented_after:
        cov_parts: list[str] = []
        if missing_tier1:
            cov_parts.append("缺貨第一梯隊：" + "、".join(missing_tier1))
        if overrepresented_after:
            cov_parts.append(
                "佔比偏高：" + "、".join(f"{x['merchant']}({x['count']})" for x in overrepresented_after)
            )
        lines.append("📊 商戶均衡：" + "｜".join(cov_parts))
    if social_draft:
        tg_note = "（已同步發佈至 Telegram 頻道 ✅）" if telegram_sent else ""
        lines.append(f"\n📱 今日精選 3 大著數（Threads / FB 可直接複製）{tg_note}：\n" + social_draft)

    summary = "\n".join(lines)
    print(summary)

    if not DRY_RUN:
        review_api("POST", "/notify", payload={"message": summary})
    return 0


if __name__ == "__main__":
    sys.exit(main())

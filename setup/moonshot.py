"""Standalone, in-memory Moonshot connectivity test."""
import json
from pathlib import Path
import threading
from urllib import request, error


class NoRedirect(request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def test_key(base, model, key, effort="low"):
    prompt = "Return only a JSON object with title, summary and action_items (array of strings) in Chinese. Preserve project names, dimensions and decisions. Only include tasks still open. Note: NOVA 台灯外壳已确定用 3 毫米亚克力，不用 5 毫米了。样品已经打印好了。明天找小林询价。"
    body = {"model": model, "messages": [{"role": "user", "content": prompt}], "max_tokens": 2048}
    if model == "deepseek-flash" and effort == "disabled":
        body["thinking"] = {"type": "disabled"}
    elif effort:
        body["reasoning_effort"] = effort
    req = request.Request(base + "/chat/completions", data=json.dumps(body).encode(),
                          headers={"Authorization": "Bearer " + key, "Content-Type": "application/json"})
    try:
        with request.build_opener(NoRedirect).open(req, timeout=60) as response:
            data = json.load(response)
            reply = data["choices"][0]["message"]["content"]
        note = json.loads(reply.strip().removeprefix("```json").removesuffix("```"))
        tasks = note["action_items"]
        summary = note["summary"]
        checks = ["NOVA" in str(note), "3" in summary, "小林" in str(tasks), "打印" not in str(tasks)]
        usage = data.get("usage", {})
        return f"{model} — {sum(checks)}/4 checks, {usage.get('prompt_tokens')} in, {usage.get('completion_tokens')} out"
    except error.HTTPError as exc:
        try:
            detail = json.load(exc)["error"]
            message = str(detail.get("message", "")).lower()
            for pattern in ("insufficient balance", "insufficient quota", "credit", "organization", "concurrency", "requests per minute", "tokens per minute", "rate limit"):
                if pattern in message:
                    return f"HTTP {exc.code} — {pattern}"
            code = str(detail.get("type", "unknown"))
            if code in {"insufficient_quota", "rate_limit_reached_error", "invalid_authentication_error", "permission_denied_error", "model_not_found", "exceeded_current_quota_error"}:
                return f"HTTP {exc.code} — {code}"
        except (ValueError, KeyError, TypeError):
            pass
        return f"HTTP {exc.code} — check key, model, region and balance"
    except (ValueError, TypeError, KeyError, IndexError):
        return "Unexpected response format"
    except OSError:
        return "Connection failed or timed out"


def main():
    import tkinter as tk
    from tkinter import ttk
    root = tk.Tk()
    root.title("Nolee · Kimi model check")
    frame = ttk.Frame(root, padding=20)
    frame.pack()
    ttk.Label(frame, text="List K3 models and test the model below. One billable test.\nUse a regular API key. The key stays in memory until the test finishes.").pack()
    base = ttk.Combobox(frame, state="readonly", values=["https://api.moonshot.cn/v1", "https://api.moonshot.ai/v1"])
    base.current(0)
    base.pack(fill="x", pady=8)
    model = ttk.Entry(frame)
    model.insert(0, "kimi-k3.1-pro")
    model.pack(fill="x")
    ttk.Label(frame, text="API key").pack(anchor="w", pady=5)
    key = ttk.Entry(frame, show="*")
    key.pack(fill="x")
    status = ttk.Label(frame)
    status.pack(pady=10)

    def run():
        if not key.get().strip():
            return
        args = base.get(), model.get().strip(), key.get().strip()
        key.delete(0, "end")
        button.configure(state="disabled")
        status.configure(text="Testing…")

        def worker():
            base_url, selected, token = args
            try:
                req = request.Request(base_url + "/models", headers={"Authorization": "Bearer " + token})
                with request.build_opener(NoRedirect).open(req, timeout=15) as res:
                    ids = [m["id"] for m in json.load(res)["data"] if m["id"].startswith("kimi-k3")]
            except Exception:
                ids = []
            result = test_key(base_url, selected, token) + "\nAvailable K3 models " + ", ".join(ids)
            Path(__file__).with_name(".moonshot-result").write_text(result, encoding="utf-8")
            root.after(0, lambda: status.configure(text=result))
            root.after(0, lambda: button.configure(state="normal"))
        threading.Thread(target=worker, daemon=True).start()

    button = ttk.Button(frame, text="Test API", command=run)
    button.pack()
    root.mainloop()


if __name__ == "__main__":
    main()

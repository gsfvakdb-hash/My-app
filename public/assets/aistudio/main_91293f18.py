import os
import re
import json
import asyncio
import io
import logging
import shutil
import time
import threading
import subprocess
import tempfile
import uuid
from datetime import datetime, timedelta, date
from typing import Optional, Callable, Awaitable

import qrcode
import openpyxl
from openpyxl import Workbook
from PIL import Image, ImageDraw, ImageFont
from telegram import (
    Update,
    KeyboardButton,
    InlineKeyboardButton,
    InlineKeyboardMarkup,
    InputFile,
    ReplyKeyboardMarkup,
    ReplyKeyboardRemove,
)
from telegram.ext import (
    Application,
    CommandHandler,
    MessageHandler,
    CallbackQueryHandler,
    ChatMemberHandler,
    ContextTypes,
    filters,
)

# Button visual style copied from the supplied reference bot. Emojis and
# non-Latin characters remain unchanged; only Latin letters and digits are
# rendered in Unicode Mathematical Bold.
_BUTTON_BOLD_MAP = str.maketrans(
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789",
    "𝐀𝐁𝐂𝐃𝐄𝐅𝐆𝐇𝐈𝐉𝐊𝐋𝐌𝐍𝐎𝐏𝐐𝐑𝐒𝐓𝐔𝐕𝐖𝐗𝐘𝐙"
    "𝐚𝐛𝐜𝐝𝐞𝐟𝐠𝐡𝐢𝐣𝐤𝐥𝐦𝐧𝐨𝐩𝐪𝐫𝐬𝐭𝐮𝐯𝐰𝐱𝐲𝐳"
    "𝟎𝟏𝟐𝟑𝟒𝟓𝟔𝟕𝟖𝟗",
)
_BUTTON_PLAIN_MAP = str.maketrans(
    "𝐀𝐁𝐂𝐃𝐄𝐅𝐆𝐇𝐈𝐉𝐊𝐋𝐌𝐍𝐎𝐏𝐐𝐑𝐒𝐓𝐔𝐕𝐖𝐗𝐘𝐙"
    "𝐚𝐛𝐜𝐝𝐞𝐟𝐠𝐡𝐢𝐣𝐤𝐥𝐦𝐧𝐨𝐩𝐪𝐫𝐬𝐭𝐮𝐯𝐰𝐱𝐲𝐳"
    "𝟎𝟏𝟐𝟑𝟒𝟓𝟔𝟕𝟖𝟗",
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789",
)

def _button_display_text(text: str) -> str:
    return str(text).translate(_BUTTON_BOLD_MAP)

def _button_input_text(text: str) -> str:
    return str(text).translate(_BUTTON_PLAIN_MAP)

class _StyledKeyboardButton(KeyboardButton):
    def __init__(self, text: str, *args, **kwargs):
        super().__init__(_button_display_text(text), *args, **kwargs)

class _StyledInlineKeyboardButton(InlineKeyboardButton):
    def __init__(self, text: str, *args, **kwargs):
        super().__init__(_button_display_text(text), *args, **kwargs)

# Direct constructor calls throughout the bot receive the same visual style.
KeyboardButton = _StyledKeyboardButton
InlineKeyboardButton = _StyledInlineKeyboardButton


logging.basicConfig(
    format="%(asctime)s - %(name)s - %(levelname)s - %(message)s",
    level=logging.INFO,
)
logger = logging.getLogger(__name__)

_background_tasks: set = set()

HARDCODED_ADMIN_IDS = {6013092363, 6693602209, 6991526772, 6089501157}

BOT_DIR            = os.path.dirname(__file__)
SESSION_DIR        = os.path.join(BOT_DIR, "sessions")
USERS_FILE         = os.path.join(BOT_DIR, "users.json")
ACTIVITY_LOG_FILE  = os.path.join(BOT_DIR, "activity_log.json")
SCHED_BC_FILE      = os.path.join(BOT_DIR, "scheduled_broadcasts.json")
SETTINGS_FILE      = os.path.join(BOT_DIR, "settings.json")
CHECK_HISTORY_FILE = os.path.join(BOT_DIR, "check_history.json")
ADMINS_FILE        = os.path.join(BOT_DIR, "admins.json")
LAST_RESULTS_FILE  = os.path.join(BOT_DIR, "last_results.json")
USER_LANG_FILE     = os.path.join(BOT_DIR, "user_lang.json")
PREMIUM_FILE       = os.path.join(BOT_DIR, "premium.json")

os.makedirs(SESSION_DIR, exist_ok=True)

# Telegram bot token
# Replace this value with the newly generated token from BotFather.
TOKEN = "9036036869:AAFwMbFgiFT_rrkM2ZS9VNXvP8B49XJjB2M"

if not TOKEN or TOKEN == "PASTE_YOUR_TELEGRAM_BOT_TOKEN_HERE":
    raise RuntimeError("Set the Telegram bot token in main.py!")


# ─── Embedded WhatsApp bridge source (kept in this single file) ────────────────
_EMBEDDED_BRIDGE_JS = "import {\n  makeWASocket,\n  useMultiFileAuthState,\n  DisconnectReason,\n  fetchLatestBaileysVersion,\n  makeCacheableSignalKeyStore,\n  Browsers,\n} from '@whiskeysockets/baileys';\nimport { Boom } from '@hapi/boom';\nimport fs from 'fs';\nimport path from 'path';\nimport { fileURLToPath } from 'url';\nimport readline from 'readline';\n\nconst __dirname = path.dirname(fileURLToPath(import.meta.url));\nconst SESSION_DIR = process.argv[2] || path.join(__dirname, 'sessions');\n\nif (!fs.existsSync(SESSION_DIR)) fs.mkdirSync(SESSION_DIR, { recursive: true });\n\nconst silentLogger = {\n  level: 'silent',\n  trace: () => {}, debug: () => {}, info: () => {},\n  warn: () => {}, error: () => {}, fatal: () => {},\n  child: () => silentLogger,\n};\n\nfunction log(msg) {\n  process.stderr.write(`[wa_bridge] ${msg}\\n`);\n}\n\nlet waSocket = null;\nlet isConnected = false;\nlet usePairingCodeGlobal = false;\nlet phoneNumberGlobal = '';\nlet pairingRequested = false;\n\nfunction send(obj) {\n  process.stdout.write(JSON.stringify(obj) + '\\n');\n}\n\nasync function startSocket(usePairingCode, phoneNumber) {\n  usePairingCodeGlobal = usePairingCode;\n  phoneNumberGlobal = phoneNumber;\n\n  const { state, saveCreds } = await useMultiFileAuthState(SESSION_DIR);\n  const { version } = await fetchLatestBaileysVersion();\n\n  log(`Starting socket. usePairingCode=${usePairingCode}, phone=${phoneNumber}`);\n\n  waSocket = makeWASocket({\n    version,\n    auth: {\n      creds: state.creds,\n      keys: makeCacheableSignalKeyStore(state.keys, silentLogger),\n    },\n    logger: silentLogger,\n    browser: usePairingCode ? Browsers.ubuntu('Chrome') : Browsers.appropriate('Chrome'),\n    printQRInTerminal: false,\n    markOnlineOnConnect: false,\n    syncFullHistory: false,\n    connectTimeoutMs: 60000,\n    defaultQueryTimeoutMs: 30000,\n    keepAliveIntervalMs: 10000,\n  });\n\n  waSocket.ev.on('creds.update', saveCreds);\n\n  waSocket.ev.on('connection.update', async ({ connection, lastDisconnect, qr }) => {\n    log(`connection.update: connection=${connection}, hasQR=${!!qr}`);\n\n    if (qr) {\n      if (usePairingCode && phoneNumber && !pairingRequested && !state.creds.registered) {\n        pairingRequested = true;\n        log('Requesting pairing code...');\n        try {\n          const cleanPhone = phoneNumber.replace(/\\D/g, '');\n          const code = await waSocket.requestPairingCode(cleanPhone);\n          log(`Pairing code received: ${code}`);\n          send({ type: 'pairing_code', code });\n        } catch (e) {\n          log(`Pairing code error: ${e.message}`);\n          send({ type: 'pairing_error', message: e.message });\n        }\n      } else if (!usePairingCode) {\n        log('Sending QR data');\n        send({ type: 'qr', data: qr });\n      }\n    }\n\n    if (connection === 'open') {\n      log('Connection opened!');\n      isConnected = true;\n      send({ type: 'connected' });\n    }\n\n    if (connection === 'close') {\n      const wasConnected = isConnected;\n      isConnected = false;\n      const boom = new Boom(lastDisconnect?.error);\n      const statusCode = boom?.output?.statusCode;\n      log(`Connection closed. statusCode=${statusCode}, wasConnected=${wasConnected}`);\n\n      if (statusCode === DisconnectReason.loggedOut) {\n        log('Logged out. Sending disconnected event.');\n        send({ type: 'disconnected', reason: 'logged_out', wasConnected });\n      } else if (wasConnected) {\n        log('Was connected, now disconnected. Sending disconnected event.');\n        send({ type: 'disconnected', reason: 'disconnected', wasConnected });\n      } else {\n        // Not yet connected and not logged out — could be during pairing process\n        // Reconnect automatically by restarting the socket\n        log('Closed before full connection. Reconnecting in 3s...');\n        setTimeout(async () => {\n          try {\n            log('Restarting socket...');\n            await startSocket(usePairingCodeGlobal, phoneNumberGlobal);\n          } catch (e) {\n            log(`Reconnect error: ${e.message}`);\n            send({ type: 'disconnected', reason: 'reconnect_failed', wasConnected: false });\n          }\n        }, 3000);\n      }\n    }\n  });\n}\n\nasync function checkNumber(phone, reqId) {\n  if (!waSocket || !isConnected) {\n    send({ type: 'check_result', phone, req_id: reqId, exists: null, error: 'not_connected' });\n    return;\n  }\n  try {\n    const jid = `${phone}@s.whatsapp.net`;\n    const results = await waSocket.onWhatsApp(jid);\n    const exists = Array.isArray(results) && results.length > 0 ? results[0].exists === true : false;\n    send({ type: 'check_result', phone, req_id: reqId, exists });\n  } catch (e) {\n    log(`checkNumber error for ${phone}: ${e.message}`);\n    send({ type: 'check_result', phone, req_id: reqId, exists: null, error: e.message });\n  }\n}\n\nasync function disconnect() {\n  log('Disconnecting...');\n  if (waSocket) {\n    try { waSocket.end(); } catch (_) {}\n    waSocket = null;\n  }\n  isConnected = false;\n  send({ type: 'ok' });\n}\n\nconst rl = readline.createInterface({ input: process.stdin });\nrl.on('line', async (line) => {\n  try {\n    const cmd = JSON.parse(line.trim());\n    log(`Received command: ${cmd.action}`);\n    if (cmd.action === 'start') {\n      await startSocket(cmd.use_pairing_code, cmd.phone_number);\n    } else if (cmd.action === 'check') {\n      await checkNumber(cmd.phone, cmd.req_id);\n    } else if (cmd.action === 'disconnect') {\n      await disconnect();\n    }\n  } catch (e) {\n    log(`Command error: ${e.message}`);\n    send({ type: 'error', message: e.message });\n  }\n});\n\nprocess.on('SIGTERM', async () => {\n  await disconnect();\n  process.exit(0);\n});\n\nprocess.on('uncaughtException', (e) => {\n  log(`Uncaught exception: ${e.message}`);\n});\n\nprocess.on('unhandledRejection', (reason) => {\n  log(`Unhandled rejection: ${reason}`);\n});\n"
BRIDGE_JS = os.path.join(tempfile.gettempdir(), "sxchecker_embedded_wa_bridge.js")

def _ensure_embedded_bridge_js():
    """Write the embedded Node bridge to a temporary runtime file when needed."""
    try:
        current = None
        if os.path.exists(BRIDGE_JS):
            with open(BRIDGE_JS, "r", encoding="utf-8") as f:
                current = f.read()
        if current != _EMBEDDED_BRIDGE_JS:
            tmp = BRIDGE_JS + ".tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                f.write(_EMBEDDED_BRIDGE_JS)
            os.replace(tmp, BRIDGE_JS)
    except OSError as exc:
        raise RuntimeError(f"Embedded WhatsApp bridge file could not be prepared: {exc}") from exc

class WhatsAppBridge:
    def __init__(self, session_dir: str):
        self.session_dir = session_dir
        self.process: Optional[asyncio.subprocess.Process] = None
        self._pending_checks: dict = {}
        self._reader_task: Optional[asyncio.Task] = None
        self.pairing_requested = False
        self.registered = False
        self._on_qr: Optional[Callable] = None
        self._on_pairing_code: Optional[Callable] = None
        self._on_pairing_error: Optional[Callable] = None
        self._on_connected: Optional[Callable] = None
        self._on_disconnected: Optional[Callable] = None
        self._was_connected = False

    async def start(
        self,
        use_pairing_code: bool,
        phone_number: Optional[str],
        on_qr: Callable[[str], Awaitable[None]],
        on_pairing_code: Callable[[str], Awaitable[None]],
        on_pairing_error: Callable[[str], Awaitable[None]],
        on_connected: Callable[[], Awaitable[None]],
        on_disconnected: Callable[[str, bool], Awaitable[None]],
    ):
        self._on_qr = on_qr
        self._on_pairing_code = on_pairing_code
        self._on_pairing_error = on_pairing_error
        self._on_connected = on_connected
        self._on_disconnected = on_disconnected

        _ensure_embedded_bridge_js()
        node_bin = self._find_node()
        self.process = await asyncio.create_subprocess_exec(
            node_bin,
            BRIDGE_JS,
            self.session_dir,
            stdin=asyncio.subprocess.PIPE,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )

        # Store reader task on self so it can't be garbage collected
        self._reader_task = asyncio.create_task(self._read_loop())
        self._stderr_task = asyncio.create_task(self._stderr_loop())

        cmd = {
            "action": "start",
            "use_pairing_code": use_pairing_code,
            "phone_number": phone_number or "",
        }
        await self._send(cmd)

    def _find_node(self) -> str:
        for candidate in ["node", "/usr/bin/node", "/usr/local/bin/node"]:
            try:
                result = subprocess.run(
                    [candidate, "--version"],
                    capture_output=True,
                    timeout=5,
                )
                if result.returncode == 0:
                    return candidate
            except Exception:
                continue
        raise RuntimeError("Node.js not found. Please ensure Node.js is installed.")

    async def _send(self, obj: dict):
        if self.process and self.process.stdin:
            line = (json.dumps(obj) + "\n").encode()
            self.process.stdin.write(line)
            await self.process.stdin.drain()

    async def _stderr_loop(self):
        """Read stderr from the Node.js process and log it."""
        while self.process and self.process.stderr:
            try:
                line = await self.process.stderr.readline()
                if not line:
                    break
                msg = line.decode().strip()
                if msg:
                    logger.info(f"[bridge] {msg}")
            except asyncio.CancelledError:
                break
            except Exception:
                break

    async def _read_loop(self):
        """Read stdout JSON events from the Node.js process."""
        while self.process and self.process.stdout:
            try:
                line = await self.process.stdout.readline()
                if not line:
                    logger.warning("Bridge stdout closed")
                    break
                text = line.decode().strip()
                if not text:
                    continue
                try:
                    data = json.loads(text)
                except json.JSONDecodeError as e:
                    logger.error(f"Bridge JSON parse error: {e} — raw: {text!r}")
                    continue
                await self._handle_event(data)
            except asyncio.CancelledError:
                break
            except Exception as e:
                logger.error(f"Bridge read error: {e}", exc_info=True)

    async def _safe_call(self, callback, *args):
        """Call a callback safely, logging any exceptions."""
        if callback is None:
            return
        try:
            await callback(*args)
        except Exception as e:
            logger.error(f"Callback {callback.__name__} error: {e}", exc_info=True)

    async def _handle_event(self, data: dict):
        event_type = data.get("type")
        logger.info(f"Bridge event: {event_type}")

        if event_type == "qr":
            await self._safe_call(self._on_qr, data["data"])

        elif event_type == "pairing_code":
            code = data.get("code", "")
            self.pairing_requested = True
            await self._safe_call(self._on_pairing_code, code)

        elif event_type == "pairing_error":
            msg = data.get("message", "Unknown error")
            await self._safe_call(self._on_pairing_error, msg)

        elif event_type == "connected":
            self._was_connected = True
            await self._safe_call(self._on_connected)

        elif event_type == "disconnected":
            reason = data.get("reason", "disconnected")
            was = data.get("wasConnected", self._was_connected)
            if was:
                self._was_connected = False
            await self._safe_call(self._on_disconnected, reason, was)

        elif event_type == "check_result":
            req_id = data.get("req_id")
            if req_id and req_id in self._pending_checks:
                future = self._pending_checks.pop(req_id)
                if not future.done():
                    error = data.get("error")
                    future.set_result(None if error else data.get("exists"))

        elif event_type == "error":
            logger.error(f"Bridge JS error: {data.get('message')}")

        else:
            logger.debug(f"Unknown bridge event: {data}")

    async def check_number(self, phone: str) -> Optional[bool]:
        loop = asyncio.get_running_loop()
        req_id = str(uuid.uuid4())
        future: asyncio.Future = loop.create_future()
        self._pending_checks[req_id] = future
        await self._send({"action": "check", "phone": phone, "req_id": req_id})
        try:
            return await asyncio.wait_for(future, timeout=15)
        except asyncio.TimeoutError:
            self._pending_checks.pop(req_id, None)
            return None

    async def disconnect(self):
        if self.process:
            try:
                await self._send({"action": "disconnect"})
                await asyncio.sleep(0.5)
            except Exception:
                pass
            for task in [self._reader_task, getattr(self, '_stderr_task', None)]:
                if task:
                    task.cancel()
            try:
                self.process.terminate()
                await asyncio.wait_for(self.process.wait(), timeout=5)
            except Exception:
                pass
            self.process = None


# ─── Bilingual UI strings ────────────────────────────────────────────────────────
_UI = {
    "bn": {
        "checking_progress": (
            "🔍 *Check in progress...*\n\n"
            "✅ Found: {has}\n❌ Not Found: {no}\n⚠️ Error: {err}\n📊 Progress: {done}/{total}"
        ),
        "check_done": (
            "📊 *Final result of the check*\n"
            "━━━━━━━━━━━━━━━━━━━━━\n"
            "✅ Has WhatsApp: *{has}*\n"
            "❌ No WhatsApp: *{no}*\n"
            "⚠️ Error: *{err}*\n"
            "📌 Total Checked: *{total}*\n"
            "━━━━━━━━━━━━━━━━━━━━━"
        ),
        "has_wa_list": "✅ *Has WhatsApp:*",
        "no_wa_list": "❌ *No WhatsApp:*",
        "has_wa_caption": "✅ Numbers WITH WhatsApp — {count} numbers",
        "no_wa_caption": "❌ Numbers WITHOUT WhatsApp — {count} numbers",
        "limit_ok": (
            "📊 *Your daily limit status*\n\n"
            "Today's limit: *{limit}*\n"
            "Checked: *{used}*\n"
            "Remaining: *{remaining}* ✅\n\n"
            "The limit resets every day after 12:00 PM."
        ),
        "limit_done": (
            "📊 *Your daily limit is over!*\n\n"
            "Today's limit: *{limit}*\n"
            "Checked: *{used}*\n"
            "Remaining: *0* ❌\n\n"
            "Send message to admin to increase your limit."
        ),
        "dl_caption": (
            "📥 *Last check result* ({time})\n\n"
            "✅ Has WhatsApp: *{has}*\n"
            "❌ No WhatsApp: *{no}*"
        ),
        "no_results": "❌ No check results yet.\nPlease check some numbers first.",
        "lang_switched": "🌐 Language switched to English.",
        "queue_added": "✅ *{count} numbers added to the queue.*\nIt will start automatically when the previous check is completed.",
        "queue_next": "▶️ *Starting the next check for {count} queued numbers...*",
    },
    "en": {
        "checking_progress": (
            "🔍 *Checking in progress...*\n\n"
            "✅ Found: {has}\n❌ Not Found: {no}\n⚠️ Error: {err}\n📊 Progress: {done}/{total}"
        ),
        "check_done": (
            "📊 *Final Check Results*\n"
            "━━━━━━━━━━━━━━━━━━━━━\n"
            "✅ Has WhatsApp: *{has}*\n"
            "❌ No WhatsApp: *{no}*\n"
            "⚠️ Error: *{err}*\n"
            "📌 Total Checked: *{total}*\n"
            "━━━━━━━━━━━━━━━━━━━━━"
        ),
        "has_wa_list": "✅ *Has WhatsApp:*",
        "no_wa_list": "❌ *No WhatsApp:*",
        "has_wa_caption": "✅ Numbers WITH WhatsApp — {count} numbers",
        "no_wa_caption": "❌ Numbers WITHOUT WhatsApp — {count} numbers",
        "limit_ok": (
            "📊 *Your Daily Limit Status*\n\n"
            "Today's limit: *{limit}*\n"
            "Checked: *{used}*\n"
            "Remaining: *{remaining}* ✅\n\n"
            "Limit resets at midnight every day."
        ),
        "limit_done": (
            "📊 *Daily Limit Exhausted!*\n\n"
            "Today's limit: *{limit}*\n"
            "Checked: *{used}*\n"
            "Remaining: *0* ❌\n\n"
            "Contact admin to increase your limit."
        ),
        "dl_caption": (
            "📥 *Last Check Results* ({time})\n\n"
            "✅ Has WhatsApp: *{has}*\n"
            "❌ No WhatsApp: *{no}*"
        ),
        "no_results": "❌ No check results yet.\nPlease check some numbers first.",
        "lang_switched": "🌐 Language switched to English.",
        "queue_added": "✅ *{count} numbers added to queue.*\nWill start after current check finishes.",
        "queue_next": "▶️ *Starting next {count} numbers from queue...*",
    },
}

wa_bridge: Optional[WhatsAppBridge] = None
is_connected = False
is_connecting = False
connected_chat_id: Optional[int] = None
pending_pairing_phone: Optional[str] = None
bot_maintenance_mode = False

# ─── Per-user WhatsApp bridges (for user_own_wa_mode) ────────────────────────────
user_wa_bridges: dict = {}
user_wa_connected: dict = {}
user_wa_connecting: dict = {}

# ─── Button labels ──────────────────────────────────────────────────────────────
BTN_USERS             = "👥 All Users"
BTN_BAN               = "🚫 Ban User"
BTN_UNBAN             = "🔓 Unban User"
BTN_BROADCAST         = "📢 Broadcast"
BTN_STATS             = "📊 Statistics"
BTN_CLOSE             = "🔙 Close Panel"
BTN_SEARCH            = "🔍 User Search"
BTN_MSG_USER          = "💬 Message to User"
BTN_EXPORT            = "📤 Export Users"
BTN_BANNED_LIST       = "🚫 Banned List"
BTN_BOT_TOGGLE        = "🤖 Bot On/Off"
BTN_SCHED_BC          = "📣 Scheduled Broadcast"
BTN_USER_TOOLS_CLOSED = "👤 User Tools ▼"
BTN_BROADCAST_CLOSED  = "📢 Broadcast ▼"
BTN_BAN_TOOLS_CLOSED  = "🔐 Ban Tools ▼"
BTN_BACK              = "🔙 Back"
BTN_CHECK_HISTORY     = "📊 Check History"
BTN_TOP_USERS         = "🏆 Top Users"
BTN_USER_DETAIL       = "🔍 User Detail"
BTN_PIN_MSG           = "📌 Pin Message"
BTN_BOT_SETTINGS      = "⚙️ Bot Settings ▼"
BTN_ADMIN_MGMT        = "👑 Admin Management ▼"
BTN_SET_DELAY         = "⏱ Delay Set"
BTN_SET_LIMIT         = "🔢 Check Limit Set"
BTN_SET_WELCOME       = "💬 Welcome Message Set"
BTN_SET_REPORT        = "📈 Daily Report Set"
BTN_ADD_ADMIN         = "➕ Add Admin"
BTN_REMOVE_ADMIN      = "➖ Remove Admin"
BTN_DOWNLOAD_RESULTS  = "📥 Download Results"
BTN_CONNECT_WA        = "🔗 Connect WhatsApp"
BTN_HOW_TO_USE        = "📖 How to Use"
BTN_USER_WA_MODE      = "🔗 User WA Mode"
BTN_MY_LIMIT          = "📊 My Limit"
BTN_ALL_NUMBER_FILE   = "📁 All Number File"
BTN_FULL_USER_INFO    = "👁 Full User Info"
BTN_PREMIUM_MGMT      = "⭐ Premium Users ▼"
BTN_ADD_PREMIUM       = "➕ Add Premium"
BTN_REMOVE_PREMIUM    = "➖ Remove Premium"
BTN_LIST_PREMIUM      = "📋 Premium List"

# ─── Keyboards ──────────────────────────────────────────────────────────────────
def _styled_button(text: str, style: str = "primary") -> KeyboardButton:
    return KeyboardButton(text, api_kwargs={"style": style})

def get_admin_keyboard() -> ReplyKeyboardMarkup:
    rows = [
        [_styled_button(BTN_USERS), _styled_button(BTN_STATS)],
        [_styled_button(BTN_BAN_TOOLS_CLOSED, "danger"), _styled_button(BTN_EXPORT)],
        [_styled_button(BTN_BROADCAST_CLOSED), _styled_button(BTN_USER_TOOLS_CLOSED)],
        [_styled_button(BTN_BOT_SETTINGS), _styled_button(BTN_ADMIN_MGMT)],
        [_styled_button(BTN_PREMIUM_MGMT, "success")],
    ]
    return ReplyKeyboardMarkup(rows, resize_keyboard=True, one_time_keyboard=False)

def get_premium_keyboard() -> ReplyKeyboardMarkup:
    return ReplyKeyboardMarkup(
        [
            [_styled_button(BTN_ADD_PREMIUM, "success"), _styled_button(BTN_REMOVE_PREMIUM, "danger")],
            [_styled_button(BTN_LIST_PREMIUM)],
            [_styled_button(BTN_BACK)],
        ],
        resize_keyboard=True,
    )

def get_ban_tools_keyboard() -> ReplyKeyboardMarkup:
    return ReplyKeyboardMarkup(
        [
            [_styled_button(BTN_BAN, "danger"), _styled_button(BTN_UNBAN, "success")],
            [_styled_button(BTN_BANNED_LIST, "danger")],
            [_styled_button(BTN_BACK)],
        ],
        resize_keyboard=True,
    )

def get_broadcast_keyboard() -> ReplyKeyboardMarkup:
    return ReplyKeyboardMarkup(
        [
            [_styled_button(BTN_BROADCAST, "success"), _styled_button(BTN_SCHED_BC)],
            [_styled_button(BTN_BACK)],
        ],
        resize_keyboard=True,
    )

def get_user_tools_keyboard() -> ReplyKeyboardMarkup:
    return ReplyKeyboardMarkup(
        [
            [_styled_button(BTN_FULL_USER_INFO), _styled_button(BTN_MSG_USER)],
            [_styled_button(BTN_USER_DETAIL)],
            [_styled_button(BTN_BACK)],
        ],
        resize_keyboard=True,
    )

def get_bot_settings_keyboard() -> ReplyKeyboardMarkup:
    return ReplyKeyboardMarkup(
        [
            [_styled_button(BTN_SET_DELAY), _styled_button(BTN_SET_LIMIT)],
            [_styled_button(BTN_SET_WELCOME)],
            [_styled_button(BTN_USER_WA_MODE, "success")],
            [_styled_button(BTN_BACK)],
        ],
        resize_keyboard=True,
    )

def get_admin_mgmt_keyboard() -> ReplyKeyboardMarkup:
    return ReplyKeyboardMarkup(
        [
            [_styled_button(BTN_ADD_ADMIN, "success"), _styled_button(BTN_REMOVE_ADMIN, "danger")],
            [_styled_button(BTN_BACK)],
        ],
        resize_keyboard=True,
    )

def get_user_keyboard() -> ReplyKeyboardMarkup:
    return ReplyKeyboardMarkup(
        [
            [
                KeyboardButton(BTN_CONNECT_WA, api_kwargs={"style": "success"}),
                KeyboardButton(BTN_MY_LIMIT, api_kwargs={"style": "primary"}),
            ],
            [
                KeyboardButton(BTN_HOW_TO_USE, api_kwargs={"style": "primary"}),
                KeyboardButton(BTN_ALL_NUMBER_FILE, api_kwargs={"style": "primary"}),
            ],
        ],
        resize_keyboard=True,
    )

ADMIN_KEYBOARD        = get_admin_keyboard()
BAN_TOOLS_KEYBOARD    = get_ban_tools_keyboard()
BROADCAST_KEYBOARD    = get_broadcast_keyboard()
USER_TOOLS_KEYBOARD   = get_user_tools_keyboard()
BOT_SETTINGS_KEYBOARD = get_bot_settings_keyboard()
ADMIN_MGMT_KEYBOARD   = get_admin_mgmt_keyboard()
PREMIUM_KEYBOARD      = get_premium_keyboard()
USER_KEYBOARD         = get_user_keyboard()

ADMIN_ACTIONS = {
    "broadcast", "ban", "unban",
    "search_user", "msg_user_id", "msg_user_text",
    "sched_bc_time", "sched_bc_msg",
    "set_delay", "set_limit", "set_welcome", "set_report",
    "add_admin", "remove_admin",
    "check_history_uid", "full_user_info",
    "add_premium_id", "add_premium_days", "add_premium_limit",
    "remove_premium_id",
}

# ════════════════════════════════════════════════════════════════════════════════
# IN-MEMORY CACHE LAYER  (10,000+ concurrent user-ready)
# All data is loaded once at startup and kept in memory.
# Writes update memory immediately, then flush to disk in the background.
# Each store has its own threading.RLock to prevent concurrent corruption.
# ════════════════════════════════════════════════════════════════════════════════

# ── Per-user processing lock: prevents the same user from running two
#    number-check jobs simultaneously (memory-only, no disk I/O needed).
_user_check_locks: dict = {}
_user_check_locks_meta = threading.Lock()
# ── Per-user pending batch queue (for 2nd/3rd file sent while checking) ────────
_user_queued_batches: dict = {}  # user_id -> list of (numbers, update, context)

def _get_user_check_lock(user_id: int) -> asyncio.Lock:
    with _user_check_locks_meta:
        if user_id not in _user_check_locks:
            _user_check_locks[user_id] = asyncio.Lock()
        return _user_check_locks[user_id]

# ── Generic safe async background save (never blocks the event loop) ──────────
def _bg_save(path: str, data, *, indent: Optional[int] = 2):
    """Write *data* to *path* on a worker thread (fire-and-forget)."""
    def _write():
        tmp = path + ".tmp"
        try:
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(data, f, ensure_ascii=False, indent=indent)
            os.replace(tmp, path)
        except Exception as exc:
            logger.error(f"_bg_save({path}): {exc}")
    t = threading.Thread(target=_write, daemon=True)
    t.start()

# ─── Settings ────────────────────────────────────────────────────────────────────
DEFAULT_SETTINGS = {
    "delay": 2.5,
    "check_limit": 0,
    "daily_report_enabled": False,
    "daily_report_hour": 8,
    "welcome_message": "",
    "pin_message": "",
    "user_own_wa_mode": False,
}

_settings_lock = threading.RLock()
_settings_cache: dict = {}

def _init_settings_cache():
    global _settings_cache
    if os.path.exists(SETTINGS_FILE):
        try:
            with open(SETTINGS_FILE, "r", encoding="utf-8") as f:
                _settings_cache = {**DEFAULT_SETTINGS, **json.load(f)}
            return
        except Exception:
            pass
    _settings_cache = dict(DEFAULT_SETTINGS)

def get_setting(key: str):
    with _settings_lock:
        return _settings_cache.get(key, DEFAULT_SETTINGS.get(key))

def set_setting(key: str, value):
    with _settings_lock:
        _settings_cache[key] = value
        snapshot = dict(_settings_cache)
    _bg_save(SETTINGS_FILE, snapshot)

# ─── Dynamic admins ──────────────────────────────────────────────────────────────
_admins_lock = threading.RLock()
_admins_cache: set = set()

def _init_admins_cache():
    global _admins_cache
    if os.path.exists(ADMINS_FILE):
        try:
            with open(ADMINS_FILE, "r", encoding="utf-8") as f:
                _admins_cache = set(json.load(f))
            return
        except Exception:
            pass
    _admins_cache = set()

def is_admin(user_id: int) -> bool:
    with _admins_lock:
        return user_id in HARDCODED_ADMIN_IDS or user_id in _admins_cache

def add_admin(user_id: int):
    with _admins_lock:
        _admins_cache.add(user_id)
        snapshot = list(_admins_cache)
    _bg_save(ADMINS_FILE, snapshot, indent=None)

def remove_admin(user_id: int) -> bool:
    if user_id in HARDCODED_ADMIN_IDS:
        return False
    with _admins_lock:
        if user_id not in _admins_cache:
            return False
        _admins_cache.discard(user_id)
        snapshot = list(_admins_cache)
    _bg_save(ADMINS_FILE, snapshot, indent=None)
    return True

def get_all_admin_ids() -> list:
    with _admins_lock:
        return sorted(HARDCODED_ADMIN_IDS | _admins_cache)

# ─── User database ───────────────────────────────────────────────────────────────
_users_lock = threading.RLock()
_users_cache: dict = {}

def _init_users_cache():
    global _users_cache
    if os.path.exists(USERS_FILE):
        try:
            with open(USERS_FILE, "r", encoding="utf-8") as f:
                _users_cache = json.load(f)
            return
        except Exception:
            pass
    _users_cache = {}

def register_user(user) -> dict:
    uid = str(user.id)
    with _users_lock:
        if uid not in _users_cache:
            _users_cache[uid] = {
                "id": user.id,
                "name": user.full_name,
                "username": user.username or "",
                "banned": False,
                "joined": datetime.now().isoformat(),
            }
            snapshot = dict(_users_cache)
        else:
            changed = False
            if _users_cache[uid].get("name") != user.full_name:
                _users_cache[uid]["name"] = user.full_name
                changed = True
            if _users_cache[uid].get("username") != (user.username or ""):
                _users_cache[uid]["username"] = user.username or ""
                changed = True
            snapshot = dict(_users_cache) if changed else None
        record = dict(_users_cache[uid])
    if snapshot is not None:
        _bg_save(USERS_FILE, snapshot)
    return record

def is_banned(user_id: int) -> bool:
    with _users_lock:
        return _users_cache.get(str(user_id), {}).get("banned", False)

def ban_user(user_id: int) -> bool:
    uid = str(user_id)
    with _users_lock:
        if uid not in _users_cache:
            return False
        _users_cache[uid]["banned"] = True
        snapshot = dict(_users_cache)
    _bg_save(USERS_FILE, snapshot)
    return True

def unban_user(user_id: int) -> bool:
    uid = str(user_id)
    with _users_lock:
        if uid not in _users_cache:
            return False
        _users_cache[uid]["banned"] = False
        snapshot = dict(_users_cache)
    _bg_save(USERS_FILE, snapshot)
    return True

def get_all_users() -> list:
    with _users_lock:
        return list(_users_cache.values())

# ─── Check history ───────────────────────────────────────────────────────────────
_check_history_lock = threading.RLock()
_check_history_cache: dict = {}

def _init_check_history_cache():
    global _check_history_cache
    if os.path.exists(CHECK_HISTORY_FILE):
        try:
            with open(CHECK_HISTORY_FILE, "r", encoding="utf-8") as f:
                _check_history_cache = json.load(f)
            return
        except Exception:
            pass
    _check_history_cache = {}

def add_check_history(user_id: int, total: int, has_wa: int, no_wa: int):
    uid = str(user_id)
    entry = {"time": datetime.now().isoformat(), "total": total, "has_wa": has_wa, "no_wa": no_wa}
    with _check_history_lock:
        if uid not in _check_history_cache:
            _check_history_cache[uid] = []
        _check_history_cache[uid].insert(0, entry)
        if len(_check_history_cache[uid]) > 50:
            _check_history_cache[uid] = _check_history_cache[uid][:50]
        snapshot = dict(_check_history_cache)
    _bg_save(CHECK_HISTORY_FILE, snapshot)

def get_user_check_history(user_id: int) -> list:
    with _check_history_lock:
        return list(_check_history_cache.get(str(user_id), []))

def get_today_check_count(user_id: int) -> int:
    today = date.today().isoformat()
    return sum(e["total"] for e in get_user_check_history(user_id) if e.get("time", "")[:10] == today)

def get_total_check_count(user_id: int) -> int:
    return sum(e["total"] for e in get_user_check_history(user_id))

# ─── Last results ────────────────────────────────────────────────────────────────
_last_results_lock = threading.RLock()
_last_results_cache: dict = {}

def _init_last_results_cache():
    global _last_results_cache
    if os.path.exists(LAST_RESULTS_FILE):
        try:
            with open(LAST_RESULTS_FILE, "r", encoding="utf-8") as f:
                _last_results_cache = json.load(f)
            return
        except Exception:
            pass
    _last_results_cache = {}

def save_last_results(user_id: int, has_wa: list, no_wa: list):
    uid = str(user_id)
    entry = {"has_wa": has_wa, "no_wa": no_wa, "checked_at": datetime.now().isoformat()}
    with _last_results_lock:
        _last_results_cache[uid] = entry
        snapshot = dict(_last_results_cache)
    _bg_save(LAST_RESULTS_FILE, snapshot)

def get_last_results(user_id: int) -> Optional[dict]:
    with _last_results_lock:
        return _last_results_cache.get(str(user_id))

# ─── User language preference ─────────────────────────────────────────────────────
_user_lang_lock = threading.RLock()
_user_lang_cache: dict = {}

def _init_user_lang_cache():
    global _user_lang_cache
    if os.path.exists(USER_LANG_FILE):
        try:
            with open(USER_LANG_FILE, "r", encoding="utf-8") as f:
                _user_lang_cache = json.load(f)
            return
        except Exception:
            pass
    _user_lang_cache = {}

def get_user_lang(user_id: int) -> str:
    with _user_lang_lock:
        return _user_lang_cache.get(str(user_id), "bn")

def toggle_user_lang(user_id: int) -> str:
    uid = str(user_id)
    with _user_lang_lock:
        current = _user_lang_cache.get(uid, "bn")
        new_lang = "en" if current == "bn" else "bn"
        _user_lang_cache[uid] = new_lang
        snapshot = dict(_user_lang_cache)
    _bg_save(USER_LANG_FILE, snapshot)
    return new_lang

def ui(user_id: int, key: str, **kwargs) -> str:
    lang = get_user_lang(user_id)
    strings = _UI.get(lang, _UI["bn"])
    text = strings.get(key, _UI["bn"].get(key, key))
    return text.format(**kwargs) if kwargs else text

# ─── Activity log ────────────────────────────────────────────────────────────────
_activity_log_lock = threading.RLock()
_activity_log_cache: list = []

def _init_activity_log_cache():
    global _activity_log_cache
    if os.path.exists(ACTIVITY_LOG_FILE):
        try:
            with open(ACTIVITY_LOG_FILE, "r", encoding="utf-8") as f:
                _activity_log_cache = json.load(f)
            return
        except Exception:
            pass
    _activity_log_cache = []

def log_activity(action: str, admin_id: int, details: str = ""):
    entry = {"time": datetime.now().isoformat(), "admin_id": admin_id, "action": action, "details": details}
    with _activity_log_lock:
        _activity_log_cache.insert(0, entry)
        if len(_activity_log_cache) > 200:
            del _activity_log_cache[200:]
        snapshot = list(_activity_log_cache)
    _bg_save(ACTIVITY_LOG_FILE, snapshot)

# ─── Scheduled broadcasts ─────────────────────────────────────────────────────────
_sched_bc_lock = threading.RLock()
_sched_bc_cache: list = []

def _init_sched_bc_cache():
    global _sched_bc_cache
    if os.path.exists(SCHED_BC_FILE):
        try:
            with open(SCHED_BC_FILE, "r", encoding="utf-8") as f:
                _sched_bc_cache = json.load(f)
            return
        except Exception:
            pass
    _sched_bc_cache = []

def _load_scheduled_broadcasts() -> list:
    with _sched_bc_lock:
        return list(_sched_bc_cache)

def _save_scheduled_broadcasts_mem(items: list):
    with _sched_bc_lock:
        _sched_bc_cache.clear()
        _sched_bc_cache.extend(items)
    _bg_save(SCHED_BC_FILE, items)

def add_scheduled_broadcast(send_at: str, message_text: str, admin_id: int):
    item = {
        "id": str(int(time.time())),
        "send_at": send_at,
        "message": message_text,
        "admin_id": admin_id,
        "done": False,
    }
    with _sched_bc_lock:
        _sched_bc_cache.append(item)
        snapshot = list(_sched_bc_cache)
    _bg_save(SCHED_BC_FILE, snapshot)

# ─── Premium duration parser ─────────────────────────────────────────────────────
def parse_premium_duration(text: str):
    """Parse strings like '1m 15d 2h 30s' → timedelta.  m=month(30d), d=day, h=hour, s=second.
    Also accepts plain digits as days (e.g. '30' → 30 days)."""
    import re as _re
    total_seconds = 0
    found = False
    for val_s, unit in _re.findall(r'(\d+)\s*([mMdDhHsS])', text):
        v = int(val_s)
        u = unit.lower()
        found = True
        if u == 'm':
            total_seconds += v * 30 * 86400
        elif u == 'd':
            total_seconds += v * 86400
        elif u == 'h':
            total_seconds += v * 3600
        elif u == 's':
            total_seconds += v
    if not found:
        stripped = text.strip()
        if stripped.isdigit() and int(stripped) > 0:
            total_seconds = int(stripped) * 86400
            found = True
    return timedelta(seconds=total_seconds) if (found and total_seconds > 0) else None

def format_premium_duration(td: timedelta) -> str:
    """Convert timedelta to human-readable Bengali string."""
    secs = int(td.total_seconds())
    months, secs = divmod(secs, 30 * 86400)
    days, secs  = divmod(secs, 86400)
    hours, secs = divmod(secs, 3600)
    seconds     = secs
    parts = []
    if months:  parts.append(f"{months}months")
    if days:    parts.append(f"{days}day")
    if hours:   parts.append(f"{hours}bell")
    if seconds: parts.append(f"{seconds}Sec")
    return " ".join(parts) if parts else "0Sec"

# ─── Premium users ───────────────────────────────────────────────────────────────
_premium_lock = threading.RLock()
_premium_cache: dict = {}

def _init_premium_cache():
    global _premium_cache
    if os.path.exists(PREMIUM_FILE):
        try:
            with open(PREMIUM_FILE, "r", encoding="utf-8") as f:
                _premium_cache = json.load(f)
            return
        except Exception:
            pass
    _premium_cache = {}

def get_premium(user_id: int) -> Optional[dict]:
    with _premium_lock:
        return _premium_cache.get(str(user_id))

def is_premium(user_id: int) -> bool:
    p = get_premium(user_id)
    if not p:
        return False
    try:
        return datetime.fromisoformat(p["expires_at"]) > datetime.now()
    except Exception:
        return False

def add_premium(user_id: int, duration_td: timedelta, daily_limit: int, granted_by: int, duration_label: str = ""):
    uid = str(user_id)
    expires = (datetime.now() + duration_td).isoformat()
    with _premium_lock:
        _premium_cache[uid] = {
            "user_id": user_id,
            "daily_limit": daily_limit,
            "expires_at": expires,
            "duration_label": duration_label,
            "total_seconds": int(duration_td.total_seconds()),
            "granted_by": granted_by,
            "granted_at": datetime.now().isoformat(),
            "notified_expired": False,
        }
        snapshot = dict(_premium_cache)
    _bg_save(PREMIUM_FILE, snapshot)

def remove_premium(user_id: int) -> bool:
    uid = str(user_id)
    with _premium_lock:
        if uid not in _premium_cache:
            return False
        del _premium_cache[uid]
        snapshot = dict(_premium_cache)
    _bg_save(PREMIUM_FILE, snapshot)
    return True

def get_all_premium_users() -> list:
    with _premium_lock:
        return list(_premium_cache.values())

def mark_premium_expired_notified(user_id: int):
    uid = str(user_id)
    with _premium_lock:
        if uid in _premium_cache:
            _premium_cache[uid]["notified_expired"] = True
            snapshot = dict(_premium_cache)
        else:
            return
    _bg_save(PREMIUM_FILE, snapshot)

def get_premium_daily_limit(user_id: int) -> Optional[int]:
    p = get_premium(user_id)
    if p:
        try:
            if datetime.fromisoformat(p["expires_at"]) > datetime.now():
                return int(p.get("daily_limit", 0))
        except Exception:
            pass
    return None

def _init_all_caches():
    """Load all JSON stores into memory. Called once at bot startup."""
    _init_settings_cache()
    _init_admins_cache()
    _init_users_cache()
    _init_check_history_cache()
    _init_last_results_cache()
    _init_user_lang_cache()
    _init_activity_log_cache()
    _init_sched_bc_cache()
    _init_premium_cache()
    logger.info("✅ In-memory cache loaded (settings / admins / users / history / results / lang / log / sched_bc / premium)")

# ── Backward-compat shims so existing code works without rewriting every call ──
def _load_settings() -> dict:
    with _settings_lock:
        return dict(_settings_cache)

def _load_users() -> dict:
    with _users_lock:
        return dict(_users_cache)

def _save_users(users: dict):
    with _users_lock:
        _users_cache.clear()
        _users_cache.update(users)
    _bg_save(USERS_FILE, users)

def _load_check_history() -> dict:
    with _check_history_lock:
        return dict(_check_history_cache)

def _save_scheduled_broadcasts(items: list):
    _save_scheduled_broadcasts_mem(items)

# ─── Helpers ──────────────────────────────────────────────────────────────────────
def format_phone(number: str) -> str:
    cleaned = re.sub(r"\D", "", number)
    if cleaned.startswith("00"):
        cleaned = cleaned[2:]
    return cleaned

def parse_numbers(text: str) -> list:
    parts = re.split(r"[\n,;\s]+", text)
    seen = set()
    result = []
    for p in parts:
        cleaned = re.sub(r"\D", "", p.strip())
        if 5 <= len(cleaned) <= 15:
            phone = format_phone(cleaned)
            if phone not in seen:
                seen.add(phone)
                result.append(phone)
    return result

def parse_xlsx_file(data: bytes) -> list:
    numbers = []
    seen = set()
    try:
        wb = openpyxl.load_workbook(io.BytesIO(data), read_only=True, data_only=True)
        for sheet in wb.worksheets:
            for row in sheet.iter_rows():
                for cell in row:
                    val = cell.value
                    if val is not None:
                        s = re.sub(r"\D", "", str(val).strip())
                        if 5 <= len(s) <= 15:
                            phone = format_phone(s)
                            if phone not in seen:
                                seen.add(phone)
                                numbers.append(phone)
        wb.close()
    except Exception as e:
        logger.error(f"XLSX parse error: {e}")
    return numbers

def parse_text_file(data: bytes) -> list:
    try:
        text = data.decode("utf-8", errors="ignore")
    except Exception:
        text = ""
    return parse_numbers(text)

def parse_file(data: bytes, filename: str) -> list:
    lower = filename.lower()
    if lower.endswith(".xlsx") or lower.endswith(".xls"):
        return parse_xlsx_file(data)
    return parse_text_file(data)

async def make_qr_image(data: str) -> bytes:
    img = qrcode.make(data)
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    buf.seek(0)
    return buf.read()

def make_connected_image() -> bytes:
    """Create a simple status image shown above the connected caption."""
    img = Image.new("RGB", (1200, 630), (18, 48, 42))
    draw = ImageDraw.Draw(img)
    try:
        title_font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 64)
        subtitle_font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 34)
    except OSError:
        title_font = ImageFont.load_default()
        subtitle_font = ImageFont.load_default()

    draw.ellipse((470, 75, 730, 335), fill=(37, 211, 102))
    draw.line((535, 205, 590, 260), fill="white", width=24)
    draw.line((590, 260, 680, 145), fill="white", width=24)

    title = "WhatsApp Connected"
    subtitle = "Ready to check numbers"
    title_box = draw.textbbox((0, 0), title, font=title_font)
    subtitle_box = draw.textbbox((0, 0), subtitle, font=subtitle_font)
    draw.text(((1200 - (title_box[2] - title_box[0])) / 2, 385), title, fill="white", font=title_font)
    draw.text(((1200 - (subtitle_box[2] - subtitle_box[0])) / 2, 480), subtitle, fill=(190, 230, 215), font=subtitle_font)

    buf = io.BytesIO()
    img.save(buf, format="PNG")
    buf.seek(0)
    return buf.read()

def _split_chunks(text: str, max_len: int = 4000) -> list:
    chunks = []
    chunk = ""
    for line in text.split("\n"):
        candidate = (chunk + "\n" + line) if chunk else line
        if len(candidate) > max_len:
            chunks.append(chunk)
            chunk = line
        else:
            chunk = candidate
    if chunk:
        chunks.append(chunk)
    return chunks

def make_results_excel(has_wa: list, no_wa: list, errors: list = None) -> io.BytesIO:
    if errors is None:
        errors = []
    wb = Workbook()
    ws = wb.active
    ws.title = "result"
    ws.append(["No", "WhatsAppStatus"])
    for n in has_wa:
        ws.append([f"+{n}", "✅there is"])
    for n in no_wa:
        ws.append([f"+{n}", "❌no"])
    for n in errors:
        ws.append([f"+{n}", "⚠️Not checked"])
    ws.column_dimensions["A"].width = 18
    ws.column_dimensions["B"].width = 15
    buf = io.BytesIO()
    wb.save(buf)
    buf.seek(0)
    return buf

# ─── WhatsApp connection ──────────────────────────────────────────────────────────
async def start_whatsapp(app: Application, use_pairing_code: bool, phone_number: Optional[str], user_id: Optional[int] = None):
    global wa_bridge, is_connected, is_connecting, connected_chat_id, pending_pairing_phone

    if user_id is not None:
        user_session_dir = os.path.join(SESSION_DIR, f"user_{user_id}")
        os.makedirs(user_session_dir, exist_ok=True)
        bridge = WhatsAppBridge(user_session_dir)
        user_wa_bridges[user_id] = bridge
    else:
        bridge = WhatsAppBridge(SESSION_DIR)
        wa_bridge = bridge

    async def on_qr(qr_data: str):
        notify_chat = user_id if user_id is not None else connected_chat_id
        try:
            qr_bytes = await make_qr_image(qr_data)
            await app.bot.send_photo(
                notify_chat,
                photo=InputFile(io.BytesIO(qr_bytes), filename="qr.png"),
                caption=(
                    "📱 *WhatsApp QR Code — Scan the code*\n\n"
                    "1️⃣ Open WhatsApp\n"
                    "2️⃣ Settings → Linked Devices\n"
                    "3️⃣ Link a Device\n"
                    "4️⃣ Scan this QR code\n\n"
                    "⏰ The QR code will expire after 60 seconds."
                ),
                parse_mode="Markdown",
            )
        except Exception as e:
            logger.error(f"QR send error: {e}")

    async def on_pairing_code(code: str):
        notify_chat = user_id if user_id is not None else connected_chat_id
        clean_phone = re.sub(r"\D", "", phone_number or "")
        parts = re.sub(r"[^A-Z0-9]", "", code.upper())
        formatted = "-".join(parts[i:i+4] for i in range(0, len(parts), 4) if parts[i:i+4])
        try:
            await app.bot.send_message(
                notify_chat,
                f"✅ *Link request sent!*\n\n"
                f"📱 *+{clean_phone}*— WhatsApp is now requesting a link.\n\n"
                f"🔔 *A new WhatsApp notification will appear*\n"
                f"→there*\"Link Device\"*or*\"Approve\"*press\n\n"
                f"━━━━━━━━━━━━━━━━━━━━━\n"
                f"📵 *If you do not receive a notification:*\n"
                f"1️⃣ WhatsApp → Settings → Linked Devices\n"
                f"2️⃣ *\"Link with phone number\"*press\n"
                f"3️⃣ Enter the following code:\n\n"
                f"🔑 `{formatted}`\n"
                f"━━━━━━━━━━━━━━━━━━━━━\n\n"
                f"⏰Code will expire in 3 minutes.\nFor new code: /connect {clean_phone}",
                parse_mode="Markdown",
            )
        except Exception as e:
            logger.error(f"Pairing code send error: {e}")

    async def on_pairing_error(msg: str):
        global is_connecting
        notify_chat = user_id if user_id is not None else connected_chat_id
        if user_id is not None:
            user_wa_connecting[user_id] = False
        else:
            is_connecting = False
        clean_phone = re.sub(r"\D", "", phone_number or "")
        try:
            await app.bot.send_message(
                notify_chat,
                f"❌ *Link request could not be sent.*\n\n"
                f"Possible causes:\n"
                f"• WhatsApp is not installed on the number\n"
                f"•Number format is wrong (day with country code)\n"
                f"•Temporary problem with server\n\n"
                f"Try again :/connect {clean_phone}",
                parse_mode="Markdown",
            )
        except Exception as e:
            logger.error(f"Pairing error send error: {e}")

    async def on_connected():
        global is_connected, is_connecting, pending_pairing_phone
        notify_chat = user_id if user_id is not None else connected_chat_id
        if user_id is not None:
            user_wa_connected[user_id] = True
            user_wa_connecting[user_id] = False
        else:
            is_connected = True
            is_connecting = False
            pending_pairing_phone = None
        try:
            connected_caption = (
                "*✅ WhatsApp connected successfully!*\n\n"
                "*Now you can:*\n"
                "*• Send numbers directly (one or more)*\n"
                "*• Send a .txt or .xlsx file*\n\n"
                "*/help — View the usage instructions*"
            )
            await app.bot.send_photo(
                notify_chat,
                photo=InputFile(io.BytesIO(make_connected_image()), filename="whatsapp_connected.png"),
                caption=connected_caption,
                parse_mode="Markdown",
            )
        except Exception as e:
            logger.error(f"Connected send error: {e}")

    async def on_disconnected(reason: str, was_connected: bool):
        global is_connected, is_connecting
        notify_chat = user_id if user_id is not None else connected_chat_id
        if user_id is not None:
            user_wa_connected[user_id] = False
            if was_connected:
                user_wa_connecting[user_id] = False
        else:
            is_connected = False
            if was_connected:
                is_connecting = False
        try:
            if "logged_out" in reason.lower():
                if user_id is not None:
                    user_wa_connecting[user_id] = False
                    user_wa_bridges.pop(user_id, None)
                    user_session_dir = os.path.join(SESSION_DIR, f"user_{user_id}")
                    shutil.rmtree(user_session_dir, ignore_errors=True)
                else:
                    is_connecting = False
                    shutil.rmtree(SESSION_DIR, ignore_errors=True)
                    os.makedirs(SESSION_DIR, exist_ok=True)
                await app.bot.send_message(
                    notify_chat,
                    "❌ *WhatsAppLogged out.*\n/connectReconnect with",
                    parse_mode="Markdown",
                )
            elif was_connected:
                await app.bot.send_message(
                    notify_chat,
                    "⚠️ *Disconnected.*\n/connectTry again with",
                    parse_mode="Markdown",
                )
        except Exception as e:
            logger.error(f"Disconnected send error: {e}")

    try:
        await bridge.start(
            use_pairing_code=use_pairing_code,
            phone_number=phone_number,
            on_qr=on_qr,
            on_pairing_code=on_pairing_code,
            on_pairing_error=on_pairing_error,
            on_connected=on_connected,
            on_disconnected=on_disconnected,
        )
    except Exception as e:
        is_connecting = False
        logger.error(f"Bridge start error: {e}")
        try:
            await app.bot.send_message(
                connected_chat_id,
                f"❌ There was a connection problem. again /connectday\nerror:{e}",
            )
        except Exception:
            pass

# ─── Number checking ──────────────────────────────────────────────────────────────
async def process_numbers(update: Update, context: ContextTypes.DEFAULT_TYPE, numbers: list):
    global is_connected, wa_bridge
    user_id = update.effective_user.id

    user_lock = _get_user_check_lock(user_id)
    if user_lock.locked():
        # Queue this batch instead of rejecting
        if user_id not in _user_queued_batches:
            _user_queued_batches[user_id] = []
        _user_queued_batches[user_id].append((numbers, update, context))
        await update.effective_message.reply_text(
            ui(user_id, "queue_added", count=len(numbers)),
            parse_mode="Markdown",
        )
        return

    async with user_lock:
        await _process_numbers_inner(update, context, numbers)
        # Process any queued batches for this user
        while user_id in _user_queued_batches and _user_queued_batches[user_id]:
            next_numbers, next_update, next_context = _user_queued_batches[user_id].pop(0)
            await next_update.effective_message.reply_text(
                ui(user_id, "queue_next", count=len(next_numbers)),
                parse_mode="Markdown",
            )
            await _process_numbers_inner(next_update, next_context, next_numbers)
        _user_queued_batches.pop(user_id, None)

async def _process_numbers_inner(update: Update, context: ContextTypes.DEFAULT_TYPE, numbers: list):
    global is_connected, wa_bridge
    user_id = update.effective_user.id

    own_mode = get_setting("user_own_wa_mode")
    if own_mode and not is_admin(user_id):
        active_bridge = user_wa_bridges.get(user_id)
        active_connected = user_wa_connected.get(user_id, False)
        if not active_connected or not active_bridge:
            await update.effective_message.reply_text(
                "❌ *Your WhatsApp is not connected!*\n\n"
                "📌 The admin requires each user to connect their own WhatsApp account.\n\n"
                "/connect — Connect your WhatsApp",
                parse_mode="Markdown",
            )
            return
        active_bridge_to_use = active_bridge
    else:
        if not is_connected or not wa_bridge:
            await update.effective_message.reply_text(
                "❌ WhatsApp is not connected!\nUse /connect to connect WhatsApp."
            )
            return
        active_bridge_to_use = wa_bridge
    if not numbers:
        await update.effective_message.reply_text(
            "❌ No valid numbers found.\nEnter numbers with the country code (e.g., 8801XXXXXXXXX)."
        )
        return

    USER_DAILY_LIMIT = 100
    check_limit = int(get_setting("check_limit") or USER_DAILY_LIMIT)
    if not is_admin(user_id):
        today_count = get_today_check_count(user_id)
        # Premium users get their own daily limit
        prem_limit = get_premium_daily_limit(user_id)
        if prem_limit is not None:
            effective_limit = prem_limit if prem_limit > 0 else 999999
            limit_label = f"⭐ Premium Limit: *{effective_limit}*"
        else:
            effective_limit = check_limit if check_limit > 0 else USER_DAILY_LIMIT
            limit_label = f"Today's limit: *{effective_limit}*"
        admin_buttons = InlineKeyboardMarkup([
            [
                InlineKeyboardButton("⚡ Fast Admin", url="https://t.me/Limonff143", api_kwargs={"style": "primary"}),
                InlineKeyboardButton("🔰 Second Admin", url="https://t.me/saikatff143", api_kwargs={"style": "primary"}),
            ]
        ])
        if today_count >= effective_limit:
            await update.effective_message.reply_text(
                f"⚠️ *Your daily limit is over!*\n\n"
                f"{limit_label}\n"
                f"You have checked: *{today_count}*\n\n"
                f"Send message to admin to increase your limit.",
                parse_mode="Markdown",
                reply_markup=admin_buttons,
            )
            return
        if today_count + len(numbers) > effective_limit:
            remaining = max(0, effective_limit - today_count)
            numbers = numbers[:remaining]
            await update.effective_message.reply_text(
                f"⚠️ *Close to the daily limit!*\n\n"
                f"{limit_label}\n"
                f"Checked so far: *{today_count}*\n"
                f"*{remaining}* numbers will be checked now.",
                parse_mode="Markdown",
            )

    total = len(numbers)
    status_msg = await update.effective_message.reply_text(
        ui(user_id, "checking_progress", has=0, no=0, err=0, done=0, total=total),
        parse_mode="Markdown",
    )

    has_wa = []
    no_wa = []
    errors = []
    delay = float(get_setting("delay") or 2.5)

    for i, phone in enumerate(numbers):
        try:
            result = await active_bridge_to_use.check_number(phone)
            if result is True:
                has_wa.append(phone)
            elif result is False:
                no_wa.append(phone)
            else:
                errors.append(phone)
        except Exception:
            errors.append(phone)

        done = i + 1
        if done % 5 == 0 or done == total or done == 1:
            try:
                await context.bot.edit_message_text(
                    chat_id=update.effective_chat.id,
                    message_id=status_msg.message_id,
                    text=ui(user_id, "checking_progress",
                            has=len(has_wa), no=len(no_wa), err=len(errors),
                            done=done, total=total),
                    parse_mode="Markdown",
                )
            except Exception:
                pass
        if i < len(numbers) - 1:
            await asyncio.sleep(delay)

    add_check_history(user_id, total, len(has_wa), len(no_wa))
    save_last_results(user_id, has_wa, no_wa)

    result_text = ui(user_id, "check_done",
                     has=len(has_wa), no=len(no_wa), err=len(errors), total=total)
    if has_wa:
        result_text += "\n\n" + ui(user_id, "has_wa_list") + "\n" + "\n".join(f"+{n}" for n in has_wa)
    if no_wa:
        result_text += "\n\n" + ui(user_id, "no_wa_list") + "\n" + "\n".join(f"+{n}" for n in no_wa)

    for c in _split_chunks(result_text):
        await update.effective_message.reply_text(c, parse_mode="Markdown")

    ts = int(time.time())
    if has_wa:
        has_buf = io.BytesIO("\n".join(f"+{n}" for n in has_wa).encode("utf-8"))
        await update.effective_message.reply_document(
            document=InputFile(has_buf, filename=f"has_whatsapp_{ts}.txt"),
            caption=ui(user_id, "has_wa_caption", count=len(has_wa)),
        )
    if no_wa:
        no_buf = io.BytesIO("\n".join(f"+{n}" for n in no_wa).encode("utf-8"))
        await update.effective_message.reply_document(
            document=InputFile(no_buf, filename=f"no_whatsapp_{ts}.txt"),
            caption=ui(user_id, "no_wa_caption", count=len(no_wa)),
        )

# ─── Admin panel handlers ─────────────────────────────────────────────────────────
async def show_admin_panel(update: Update, context: ContextTypes.DEFAULT_TYPE):
    users = get_all_users()
    total = len(users)
    banned = sum(1 for u in users if u.get("banned"))
    active = total - banned
    status_icon = "🟢 On" if not bot_maintenance_mode else "🔴 Maintenance"
    await update.effective_message.reply_text(
        f"🛡️ *Admin Panel*\n\n"
        f"👥 Total Users: *{total}*\n"
        f"✅ Active: *{active}*\n"
        f"🚫 Banned: *{banned}*\n"
        f"🤖 Bot Status: *{status_icon}*\n\n"
        f"Choose an option from the buttons below:",
        parse_mode="Markdown",
        reply_markup=ADMIN_KEYBOARD,
    )
    guide = (
        "📋 *Admin Panel — Button Guide*\n"
        "━━━━━━━━━━━━━━━━━━━━━\n\n"

        "👥 *All Users*\n"
        "  → *The bot shows a list of all registered users.*\n"
        "  → *Each user’s ID, name, username, and status are shown.*\n\n"

        "📊 *Statistics*\n"
        "  → *Shows the bot's overall stats.*\n"
        "  → *Total users, today's new users, today's total number of checks.*\n\n"

        "📤 *Export Users*\n"
        "  → *Exports all user information as an Excel (.xlsx) file.*\n\n"

        "🔐 *Ban Tools ▼*\n"
        "  ├ *🚫 Ban User — Blocks a user from using the bot.*\n"
        "  ├ *🔓 Unban User — Removes a user’s ban.*\n"
        "  └ *🚫 Banned List — Shows all currently banned users.*\n\n"

        "📢 *Broadcast ▼*\n"
        "  ├ *📢 Broadcast — Sends instant messages to all users.*\n"
        "  └ *📣 Scheduled Broadcast — Sends the automatic sending of messages at specified times.*\n\n"

        "👤 *User Tools ▼*\n"
        "  ├ *🔍 User Search — Finds users by ID, name, or username.*\n"
        "  ├ *💬 Message to User — Sends direct messages to specific users.*\n"
        "  └ *🔍 User Detail — Shows user details and check history.*\n\n"

        "⚙️ *Bot Settings ▼*\n"
        "  ├ *⏱ Set Delay — Sets the delay time (seconds) between each number check.*\n"
        "  ├ *🔢 Set Check Limit — Sets the maximum number of checks a user can check per day.*\n"
        "  ├ *💬 Set Welcome Message — Customizes the message new users see on /start.*\n"
        "  ├ *📈 Set Daily Report — Turns automatic reporting on/off at specified times every day.*\n"
        "  └ *🔗 User WA Mode — Each user connects their own WhatsApp when enabled; otherwise, everyone shares the admin’s connection.*\n\n"

        "👑 *Admin Management ▼*\n"
        "  ├ *➕ Add Admin — Adds a new admin.*\n"
        "  └ *➖ Remove Admin — Removes an existing admin.*\n\n"

        "🔙 *Close Panel*\n"
        "  → *Closes the admin keyboard and returns to normal user view.*\n\n"

        "━━━━━━━━━━━━━━━━━━━━━\n"
        "🔧 *Commands:*\n"
        "  */connect* — Connect WhatsApp\n"
        "  */disconnect* — Disconnect WhatsApp\n"
        "  */status* — View WhatsApp connection status\n"
        "  */cancel* — Cancel running tasks"
    )
    await update.effective_message.reply_text(guide, parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD)

async def admin_show_users(update: Update, context: ContextTypes.DEFAULT_TYPE):
    users = get_all_users()
    if not users:
        await update.message.reply_text("📭 There are no users.", reply_markup=ADMIN_KEYBOARD)
        return
    lines = ["👥 *List of all users:*\n━━━━━━━━━━━━━━━━━━━━━"]
    for u in users:
        status = "🚫 Banned" if u.get("banned") else "✅ Active"
        username = f"@{u['username']}" if u.get("username") else "—"
        lines.append(
            f"🆔 `{u['id']}`\n"
            f"👤 {u['name']} ({username})\n"
            f"📌 Status: {status}\n"
            f"📅 Joined: {u.get('joined', '—')[:10]}\n"
            f"━━━━━━━━━━━━━━━━━"
        )
    for chunk in _split_chunks("\n".join(lines)):
        await update.message.reply_text(chunk, parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD)

async def admin_stats(update: Update, context: ContextTypes.DEFAULT_TYPE):
    users = get_all_users()
    total = len(users)
    banned = sum(1 for u in users if u.get("banned"))
    active = total - banned
    today = datetime.now().date().isoformat()
    new_today = sum(1 for u in users if u.get("joined", "")[:10] == today)
    h = _load_check_history()
    checks_today = sum(
        e["total"] for uid_h in h.values() for e in uid_h if e.get("time", "")[:10] == today
    )
    await update.message.reply_text(
        f"📊 *Bot Statistics*\n"
        f"━━━━━━━━━━━━━━━━━━━━━\n"
        f"👥 Total Users: *{total}*\n"
        f"✅ Active Users: *{active}*\n"
        f"🚫 Banned: *{banned}*\n"
        f"🆕 Joined Today: *{new_today}*\n"
        f"🔍 Total Checks Today: *{checks_today}*\n"
        f"━━━━━━━━━━━━━━━━━━━━━\n"
        f"📡 WhatsApp: {'✅ Connected' if is_connected else '❌ Disconnected'}\n"
        f"🤖 Bot Mode: {'🔴 Maintenance' if bot_maintenance_mode else '🟢 On'}",
        parse_mode="Markdown",
        reply_markup=ADMIN_KEYBOARD,
    )

async def admin_ask_ban(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "ban"
    await update.message.reply_text(
        "🚫 *Enter the user ID to ban:*\n\nExample:`123456789`\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD,
    )

async def admin_ask_unban(update: Update, context: ContextTypes.DEFAULT_TYPE):
    users = get_all_users()
    banned_users = [u for u in users if u.get("banned")]
    if not banned_users:
        await update.message.reply_text("✅ There are no banned users.", reply_markup=BAN_TOOLS_KEYBOARD)
        return
    lines = ["🚫 *List of banned users:*\n"]
    for u in banned_users:
        username = f"@{u['username']}" if u.get("username") else "—"
        lines.append(f"🆔 `{u['id']}` — {u['name']} ({username})")
    lines.append("\n🔓 *Enter the user ID to unban:*\nTo cancel, use /cancel")
    context.user_data["admin_action"] = "unban"
    await update.message.reply_text("\n".join(lines), parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD)

async def admin_ask_broadcast(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "broadcast"
    await update.message.reply_text(
        "📢 *Enter the broadcast message:*\n\n"
        "This message will be sent to all users.\n"
        "You can send pictures, videos or any media.\n\n"
        "To cancel, use /cancel",
        parse_mode="Markdown", reply_markup=BROADCAST_KEYBOARD,
    )

async def admin_ask_search_user(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "search_user"
    await update.message.reply_text(
        "🔍 *Find users*\n\nEnter a name, @username, or Telegram ID:\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD,
    )

def do_search_user(query: str) -> list:
    users = get_all_users()
    q = query.strip().lower().lstrip("@")
    return [
        u for u in users
        if q == str(u.get("id", "")).lower()
        or q in u.get("name", "").lower()
        or q in u.get("username", "").lower()
    ]

async def admin_ask_msg_user(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "msg_user_id"
    await update.message.reply_text(
        "💬 *Send a message to a user*\n\nFirst, enter the user’s Telegram ID:\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD,
    )

async def admin_export_users(update: Update, context: ContextTypes.DEFAULT_TYPE):
    users = get_all_users()
    if not users:
        await update.message.reply_text("📭 There are no users.", reply_markup=ADMIN_KEYBOARD)
        return
    wb = Workbook()
    ws = wb.active
    ws.title = "Users"
    ws.append(["ID", "name", "Username", "Status", "has joined"])
    ws.column_dimensions["A"].width = 15
    ws.column_dimensions["B"].width = 25
    ws.column_dimensions["C"].width = 20
    ws.column_dimensions["D"].width = 12
    ws.column_dimensions["E"].width = 20
    for u in users:
        ws.append([
            u.get("id", ""), u.get("name", ""),
            f"@{u['username']}" if u.get("username") else "",
            "the ban" if u.get("banned") else "active",
            u.get("joined", "")[:10],
        ])
    buf = io.BytesIO()
    wb.save(buf)
    buf.seek(0)
    filename = f"users_export_{datetime.now().strftime('%Y%m%d_%H%M%S')}.xlsx"
    await update.message.reply_document(
        document=InputFile(buf, filename=filename),
        caption=f"📤 *User export complete!*\nTotal: *{len(users)}* users",
        parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD,
    )
    log_activity("export_users", update.effective_user.id, f"{len(users)} users exported")

async def admin_show_banned_list(update: Update, context: ContextTypes.DEFAULT_TYPE):
    users = get_all_users()
    banned_users = [u for u in users if u.get("banned")]
    if not banned_users:
        await update.message.reply_text("✅ *There are no banned users.*", parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD)
        return
    lines = [f"🚫 *Banned User List ({len(banned_users)}users):*\n━━━━━━━━━━━━━━━━━━━━━"]
    for u in banned_users:
        username = f"@{u['username']}" if u.get("username") else "—"
        lines.append(f"🆔 `{u['id']}`\n👤 {u['name']} ({username})\n📅 Joined: {u.get('joined','—')[:10]}\n━━━━━━━━━━━━━━━━━")
    for chunk in _split_chunks("\n".join(lines)):
        await update.message.reply_text(chunk, parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD)

async def admin_toggle_bot(update: Update, context: ContextTypes.DEFAULT_TYPE):
    global bot_maintenance_mode
    bot_maintenance_mode = not bot_maintenance_mode
    status = "🔴 Maintenance mode is on" if bot_maintenance_mode else "🟢 The bot is running normally"
    log_activity("bot_toggle", update.effective_user.id, "maintenance ON" if bot_maintenance_mode else "maintenance OFF")
    await update.message.reply_text(
        f"🤖 *Bot status has changed!*\n\nCurrent Status: *{status}*\n\n"
        f"{'⚠️ Now normal users cannot use the bot.' if bot_maintenance_mode else '✅ Normal users can use the bot.'}",
        parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD,
    )

# ─── New feature handlers ─────────────────────────────────────────────────────────
async def admin_check_history(update: Update, context: ContextTypes.DEFAULT_TYPE):
    h = _load_check_history()
    if not h:
        await update.message.reply_text("📊 *No check history.*", parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD)
        return
    users = _load_users()
    lines = ["📊 *Recent Check History:*\n━━━━━━━━━━━━━━━━━━━━━"]
    count = 0
    for uid, entries in h.items():
        if count >= 20:
            break
        u = users.get(uid, {})
        name = u.get("name", f"User {uid}")
        total_all = sum(e["total"] for e in entries)
        last = entries[0] if entries else {}
        lines.append(
            f"👤 *{name}* (`{uid}`)\n"
            f"📌 Total Checks: *{total_all}* |Latest:{last.get('time','')[:16].replace('T',' ')}\n"
            f"✅ Has WhatsApp: {last.get('has_wa',0)} | ❌ No: {last.get('no_wa',0)}\n"
            f"━━━━━━━━━━━━━━━━━"
        )
        count += 1
    for chunk in _split_chunks("\n".join(lines)):
        await update.message.reply_text(chunk, parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD)

async def admin_top_users(update: Update, context: ContextTypes.DEFAULT_TYPE):
    h = _load_check_history()
    if not h:
        await update.message.reply_text("🏆 *No check yet.*", parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD)
        return
    users = _load_users()
    totals = []
    for uid, entries in h.items():
        total = sum(e["total"] for e in entries)
        u = users.get(uid, {})
        totals.append((total, uid, u.get("name", f"User {uid}")))
    totals.sort(reverse=True)
    lines = [f"🏆 *Top {min(10, len(totals))} Users(check number):*\n━━━━━━━━━━━━━━━━━━━━━"]
    medals = ["🥇", "🥈", "🥉"]
    for i, (total, uid, name) in enumerate(totals[:10], 1):
        medal = medals[i - 1] if i <= 3 else f"{i}."
        lines.append(f"{medal} *{name}* (`{uid}`)\n   📊 Total checks: *{total}*")
    await update.message.reply_text("\n".join(lines), parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD)

async def admin_ask_user_detail(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "check_history_uid"
    await update.message.reply_text(
        "🔍 *View user details*\n\nEnter the user Telegram ID:\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD,
    )

async def admin_ask_pin_msg(update: Update, context: ContextTypes.DEFAULT_TYPE):
    current = get_setting("pin_message") or "—"
    context.user_data["admin_action"] = "set_pin_msg"
    await update.message.reply_text(
        f"📌 *Set Pin Message*\n\nCurrent message:\n_{current}_\n\n"
        f"Enter new message (type `clear` to delete it):\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD,
    )

async def admin_bot_settings_menu(update: Update, context: ContextTypes.DEFAULT_TYPE):
    s = _load_settings()
    limit = s["check_limit"]
    limit_txt = f"{limit} checks" if limit > 0 else "unlimited"
    welcome_set = "✅ Set" if s["welcome_message"] else "❌ Not set"
    user_wa_mode = "🟢 On (each user connects their own account)" if s.get("user_own_wa_mode", False) else "🔴 Off (shared connection)"
    await update.message.reply_text(
        f"⚙️ *Bot Settings*\n━━━━━━━━━━━━━━━━━━━━━\n"
        f"⏱ Delay: *{s['delay']} sec*\n"
        f"🔢 Daily Limit: *{limit_txt}*\n"
        f"💬 Welcome Message: *{welcome_set}*\n"
        f"🔗 User WA Mode: *{user_wa_mode}*\n"
        f"━━━━━━━━━━━━━━━━━━━━━\nChange from the buttons below:",
        parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD,
    )

async def admin_set_delay_ask(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "set_delay"
    current = get_setting("delay")
    await update.message.reply_text(
        f"⏱ *Delay Set*\n\nCurrent: *{current} seconds*\n\nEnter a new value (e.g., `1.5`):\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD,
    )

async def admin_set_limit_ask(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "set_limit"
    current = get_setting("check_limit")
    limit_txt = f"{current}T" if current > 0 else "unlimited"
    await update.message.reply_text(
        f"🔢 *Set Daily Check Limit*\n\nCurrent limit: *{limit_txt}*\n\nEnter a new limit (0 = unlimited):\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD,
    )

async def admin_set_welcome_ask(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "set_welcome"
    current = get_setting("welcome_message") or "—"
    await update.message.reply_text(
        f"💬 *Welcome Message Set*\n\nCurrent message:\n_{current}_\n\n"
        f"Enter new welcome message (type `clear` to delete it):\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD,
    )

async def admin_set_report_ask(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "set_report"
    s = _load_settings()
    status = f"on ({s['daily_report_hour']}:00)" if s["daily_report_enabled"] else "off"
    await update.message.reply_text(
        f"📈 *Daily Report Settings*\n\nCurrent: *{status}*\n\n"
        f"Enter time 0-23 (hours), or type `off` to disable reporting:\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD,
    )

async def admin_mgmt_menu(update: Update, context: ContextTypes.DEFAULT_TYPE):
    all_admins = get_all_admin_ids()
    users = _load_users()
    lines = [f"👑 *Admin Management*\n\n*Current Admin List ({len(all_admins)}users):*\n━━━━━━━━━━━━━━━━━━━━━"]
    for aid in all_admins:
        u = users.get(str(aid), {})
        name = u.get("name", f"ID: {aid}")
        tag = " 🔒" if aid in HARDCODED_ADMIN_IDS else ""
        lines.append(f"🆔 `{aid}` — {name}{tag}")
    lines.append("\n*(🔒 = cannot be deleted)*")
    await update.message.reply_text("\n".join(lines), parse_mode="Markdown", reply_markup=ADMIN_MGMT_KEYBOARD)

async def admin_ask_add_admin(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "add_admin"
    await update.message.reply_text(
        "➕ *Add Admin*\n\nEnter the new admin's Telegram ID:\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=ADMIN_MGMT_KEYBOARD,
    )

async def admin_ask_remove_admin(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "remove_admin"
    await update.message.reply_text(
        "➖ *Remove Admin*\n\nEnter the Telegram ID to remove:\n\n*(Hardcoded admins cannot be removed.)*\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=ADMIN_MGMT_KEYBOARD,
    )

async def admin_ask_scheduled_broadcast(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "sched_bc_time"
    now = datetime.now()
    example_time = (now + timedelta(hours=1)).strftime("%Y-%m-%d %H:%M")
    await update.message.reply_text(
        f"📣 *Scheduled Broadcast*\n\nEnter the broadcast time:\nFormat:`YYYY-MM-DD HH:MM`\n\nExample:`{example_time}`\n\nTo cancel, use /cancel",
        parse_mode="Markdown", reply_markup=BROADCAST_KEYBOARD,
    )

async def do_broadcast(app: Application, message, sender_id: int):
    users = get_all_users()
    targets = [u for u in users if not u.get("banned") and u["id"] != sender_id]
    sent = failed = 0
    for u in targets:
        try:
            await message.copy(chat_id=u["id"])
            sent += 1
            await asyncio.sleep(0.05)
        except Exception as e:
            logger.warning(f"Broadcast failed for {u['id']}: {e}")
            failed += 1
    return sent, failed

async def do_ban(user_id: int, update: Update):
    if is_admin(user_id):
        await update.message.reply_text("❌ Admins cannot be banned.", reply_markup=BAN_TOOLS_KEYBOARD)
        return
    success = ban_user(user_id)
    if success:
        u = _load_users().get(str(user_id), {})
        name = u.get("name", "unknown")
        log_activity("ban", update.effective_user.id, f"banned {user_id} ({name})")
        await update.message.reply_text(f"✅ *{name}* (`{user_id}`) has been banned.", parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD)
    else:
        await update.message.reply_text(f"❌ User `{user_id}` not found.", parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD)

async def do_unban(user_id: int, update: Update):
    success = unban_user(user_id)
    if success:
        u = _load_users().get(str(user_id), {})
        name = u.get("name", "unknown")
        log_activity("unban", update.effective_user.id, f"unbanned {user_id} ({name})")
        await update.message.reply_text(f"✅ *{name}* (`{user_id}`) has been banned.", parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD)
    else:
        await update.message.reply_text(f"❌ User `{user_id}` not found.", parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD)

# ─── Premium admin handlers ───────────────────────────────────────────────────────
async def admin_premium_menu(update: Update, context: ContextTypes.DEFAULT_TYPE):
    premiums = get_all_premium_users()
    active = sum(1 for p in premiums if is_premium(p["user_id"]))
    await update.message.reply_text(
        f"⭐ *Premium Users Management*\n━━━━━━━━━━━━━━━━━━━━━\n"
        f"📦 Total Premium Users: *{len(premiums)}*\n"
        f"✅ Currently Active: *{active}*\n"
        f"━━━━━━━━━━━━━━━━━━━━━\n"
        f"Choose an option from the buttons below:",
        parse_mode="Markdown",
        reply_markup=PREMIUM_KEYBOARD,
    )

async def admin_ask_add_premium(update: Update, context: ContextTypes.DEFAULT_TYPE):
    context.user_data["admin_action"] = "add_premium_id"
    await update.message.reply_text(
        "⭐ *Grant Premium Access*\n\n"
        "Enter the user Telegram ID:\n\n"
        "To cancel, use /cancel",
        parse_mode="Markdown",
        reply_markup=PREMIUM_KEYBOARD,
    )

async def admin_ask_remove_premium(update: Update, context: ContextTypes.DEFAULT_TYPE):
    premiums = get_all_premium_users()
    if not premiums:
        await update.message.reply_text("📭 No premium users.", reply_markup=PREMIUM_KEYBOARD)
        return
    users = _load_users()
    lines = ["⭐ *Premium User List:*\n━━━━━━━━━━━━━━━━━━━━━"]
    for p in premiums:
        uid = str(p["user_id"])
        u = users.get(uid, {})
        name = u.get("name", f"User {uid}")
        status = "✅ Active" if is_premium(p["user_id"]) else "❌ Expired"
        expires = p.get("expires_at", "")[:10]
        lines.append(f"🆔 `{uid}` — {name}\n📅 Duration: {expires} | {status}")
    lines.append("\n🗑 *Which Premium user do you want to remove?*\nEnter the user Telegram ID:\n\nTo cancel, use /cancel")
    context.user_data["admin_action"] = "remove_premium_id"
    for chunk in _split_chunks("\n".join(lines)):
        await update.message.reply_text(chunk, parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD)

async def admin_list_premium(update: Update, context: ContextTypes.DEFAULT_TYPE):
    premiums = get_all_premium_users()
    if not premiums:
        await update.message.reply_text("📭 *No premium users.*", parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD)
        return
    users = _load_users()
    lines = [f"⭐ *Premium User List ({len(premiums)}users):*\n━━━━━━━━━━━━━━━━━━━━━"]
    for p in premiums:
        uid = str(p["user_id"])
        u = users.get(uid, {})
        name = u.get("name", f"User {uid}")
        username = f"@{u['username']}" if u.get("username") else "—"
        status = "✅ Active" if is_premium(p["user_id"]) else "❌ Expired"
        expires = p.get("expires_at", "")[:10]
        daily = p.get("daily_limit", 0)
        lines.append(
            f"🆔 `{uid}` — {name} ({username})\n"
            f"📅 Duration: {expires} | {status}\n"
            f"🔢 Daily Limit: *{daily}*\n"
            f"━━━━━━━━━━━━━━━━━"
        )
    for chunk in _split_chunks("\n".join(lines)):
        await update.message.reply_text(chunk, parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD)

# ─── Background tasks ─────────────────────────────────────────────────────────────
async def _premium_expiry_checker(app: Application):
    """Check for expired premium users every 10 minutes and notify them."""
    while True:
        try:
            premiums = get_all_premium_users()
            users = _load_users()
            for p in premiums:
                uid_int = p["user_id"]
                uid_str = str(uid_int)
                if p.get("notified_expired"):
                    continue
                try:
                    expires_at = datetime.fromisoformat(p["expires_at"])
                except Exception:
                    continue
                if datetime.now() >= expires_at:
                    mark_premium_expired_notified(uid_int)
                    u = users.get(uid_str, {})
                    name = u.get("name", f"User {uid_str}")
                    username_str = f"@{u['username']}" if u.get("username") else "—"
                    admin_contact_btn = InlineKeyboardMarkup([
                        [
                            InlineKeyboardButton("⚡ Fast Admin", url="https://t.me/Limonff143", api_kwargs={"style": "primary"}),
                            InlineKeyboardButton("🔰 Second Admin", url="https://t.me/saikatff143", api_kwargs={"style": "primary"}),
                        ]
                    ])
                    # Notify the user
                    try:
                        await app.bot.send_message(
                            chat_id=uid_int,
                            text=(
                                "⚠️ *Your Premium access has expired!*\n\n"
                                f"📅 Expiration: {p.get('expires_at','')[:10]}\n"
                                f"🔢 Daily limit: *{p.get('daily_limit',0)}*\n\n"
                                "Contact an admin to renew your Premium access:"
                            ),
                            parse_mode="Markdown",
                            reply_markup=admin_contact_btn,
                        )
                    except Exception as e:
                        logger.warning(f"Could not notify user {uid_int} of premium expiry: {e}")
                    # Notify all admins
                    admin_notify = (
                        f"🔔 *Premium Expired!*\n━━━━━━━━━━━━━━━━━━━━━\n"
                        f"🆔 User ID: `{uid_str}`\n"
                        f"👤 Name: *{name}*\n"
                        f"📱 Username: {username_str}\n"
                        f"📅 Expiration: {p.get('expires_at','')[:10]}\n"
                        f"🔢 Daily limit: *{p.get('daily_limit',0)}*\n"
                        f"━━━━━━━━━━━━━━━━━━━━━\n"
                        f"Use the Premium Users menu to renew this user's access."
                    )
                    for aid in get_all_admin_ids():
                        try:
                            await app.bot.send_message(chat_id=aid, text=admin_notify, parse_mode="Markdown")
                        except Exception:
                            pass
        except Exception as e:
            logger.error(f"Premium expiry checker error: {e}")
        await asyncio.sleep(600)  # check every 10 minutes

async def _scheduled_broadcast_runner(app: Application):
    while True:
        try:
            now = datetime.now()
            items = _load_scheduled_broadcasts()
            changed = False
            for item in items:
                if item.get("done"):
                    continue
                try:
                    send_at = datetime.fromisoformat(item["send_at"])
                except Exception:
                    continue
                if now >= send_at:
                    users = get_all_users()
                    targets = [u for u in users if not u.get("banned")]
                    sent = failed = 0
                    for u in targets:
                        try:
                            await app.bot.send_message(chat_id=u["id"], text=item["message"])
                            sent += 1
                            await asyncio.sleep(0.05)
                        except Exception:
                            failed += 1
                    item["done"] = True
                    changed = True
                    try:
                        await app.bot.send_message(
                            chat_id=item["admin_id"],
                            text=f"✅ *Scheduled broadcast complete!*\n\n✉️ Sent: *{sent}*\n❌ Failed: *{failed}*",
                            parse_mode="Markdown",
                        )
                    except Exception:
                        pass
            if changed:
                _save_scheduled_broadcasts(items)
        except Exception as e:
            logger.error(f"Scheduled broadcast runner error: {e}")
        await asyncio.sleep(30)

async def _daily_report_runner(app: Application):
    last_sent_date = None
    while True:
        try:
            s = _load_settings()
            if s.get("daily_report_enabled"):
                now = datetime.now()
                report_hour = int(s.get("daily_report_hour", 8))
                today = now.date()
                if now.hour == report_hour and last_sent_date != today:
                    last_sent_date = today
                    users = get_all_users()
                    total = len(users)
                    banned = sum(1 for u in users if u.get("banned"))
                    active = total - banned
                    today_str = today.isoformat()
                    new_today = sum(1 for u in users if u.get("joined", "")[:10] == today_str)
                    h = _load_check_history()
                    checks_today = sum(
                        e["total"] for uid_h in h.values() for e in uid_h if e.get("time", "")[:10] == today_str
                    )
                    user_checks_today = {
                        uid: sum(e["total"] for e in entries if e.get("time", "")[:10] == today_str)
                        for uid, entries in h.items()
                    }
                    user_checks_today = {k: v for k, v in user_checks_today.items() if v > 0}
                    top_uid = max(user_checks_today, key=user_checks_today.get) if user_checks_today else None
                    top_name = _load_users().get(top_uid, {}).get("name", top_uid) if top_uid else "—"
                    top_count = user_checks_today.get(top_uid, 0)
                    report = (
                        f"📈 *Daily Report —{today_str}*\n━━━━━━━━━━━━━━━━━━━━━\n"
                        f"👥 Total Users: *{total}*\n✅ Active: *{active}*\n🚫 Banned: *{banned}*\n"
                        f"🆕 New Today: *{new_today}*\n🔍 Total Checks Today: *{checks_today}*\n"
                        f"🏆 Today's Top: *{top_name}* ({top_count} checks)\n"
                        f"📡 WhatsApp: {'✅ Connected' if is_connected else '❌ Disconnected'}\n"
                        f"━━━━━━━━━━━━━━━━━━━━━"
                    )
                    for aid in get_all_admin_ids():
                        try:
                            await app.bot.send_message(chat_id=aid, text=report, parse_mode="Markdown")
                        except Exception:
                            pass
        except Exception as e:
            logger.error(f"Daily report runner error: {e}")
        await asyncio.sleep(60)

# ─── Commands ──────────────────────────────────────────────────────────────────────
async def cmd_start(update: Update, context: ContextTypes.DEFAULT_TYPE):
    user = update.effective_user
    register_user(user)
    if is_banned(user.id):
        await update.message.reply_text("🚫 You are banned from using this bot.")
        return
    if bot_maintenance_mode and not is_admin(user.id):
        await update.message.reply_text("🔧 *The bot is under maintenance.*\n\nPlease try again later.", parse_mode="Markdown")
        return

    pin_msg = get_setting("pin_message")
    if pin_msg:
        await update.message.reply_text(f"📌 *Pin Message:*\n\n{pin_msg}", parse_mode="Markdown")

    # Show premium notification if user is premium
    if not is_admin(user.id) and is_premium(user.id):
        prem = get_premium(user.id)
        expires_str = prem.get("expires_at", "")[:10]
        daily_lim = prem.get("daily_limit", 0)
        await update.message.reply_text(
            f"⭐ *You are a Premium Member!!*\n"
            f"📅 Duration: {expires_str}\n"
            f"🔢 Daily Limit: *{daily_lim}*",
            parse_mode="Markdown",
        )

    welcome_msg = get_setting("welcome_message")
    if welcome_msg:
        text = welcome_msg
    else:
        text = (
            "👋 *Welcome to WhatsApp Checker Bot!*\n\n"
            "Check which phone numbers have WhatsApp.\n\n"
            "📌 First connect WhatsApp using the button below."
        )

    kb = ADMIN_KEYBOARD if is_admin(user.id) else USER_KEYBOARD
    await update.message.reply_text(text, parse_mode="Markdown", reply_markup=kb)

async def cmd_menu(update: Update, context: ContextTypes.DEFAULT_TYPE):
    """Open the regular user panel without showing the welcome message again."""
    user = update.effective_user
    register_user(user)
    if is_banned(user.id):
        await update.message.reply_text("🚫 You are banned from using this bot.")
        return
    if bot_maintenance_mode and not is_admin(user.id):
        await update.message.reply_text(
            "🔧 *The bot is under maintenance.*\n\nPlease try again later.",
            parse_mode="Markdown",
        )
        return
    await update.message.reply_text(
        "📋 *User Panel*\n\nChoose an option from the menu below.",
        parse_mode="Markdown",
        reply_markup=USER_KEYBOARD,
    )

async def cmd_help(update: Update, context: ContextTypes.DEFAULT_TYPE):
    user = update.effective_user
    register_user(user)
    if is_banned(user.id):
        await update.message.reply_text("🚫 You are banned from using this bot.")
        return
    if bot_maintenance_mode and not is_admin(user.id):
        await update.message.reply_text("🔧 *The bot is under maintenance.*\n\nPlease try again later.", parse_mode="Markdown")
        return
    kb = ADMIN_KEYBOARD if is_admin(user.id) else USER_KEYBOARD
    await update.message.reply_text(
        "📖 *How to Use — WhatsApp Checker Bot*\n\n"
        "*━━ Step 1: Connect WhatsApp ━━*\n\n"
        "📷 *QR Code method:*\n"
        "Tap 🔗 Connect WhatsApp → scan the QR code in WhatsApp\n\n"
        "🔑 *Phone number method:*\n"
        "Tap 🔗 Connect WhatsApp → enter your number with country code\n"
        "Then approve the link request in WhatsApp\n\n"
        "*━━ Step 2: Check Numbers ━━*\n\n"
        "📝 *Single number:* type it and send\n"
        "`8801712345678`\n\n"
        "📝 *Multiple numbers:* one per line\n"
        "```\n8801711111111\n8801822222222\n```\n\n"
        "📁 *File upload:* send a .txt or .xlsx file\n\n"
        "⚠️ *Always include country code* (BD: 880, IN: 91, US: 1)\n\n"
        "📊 *My Limit* — see your daily check limit\n"
        "📁 *All Number File* — get number list from our channel",
        parse_mode="Markdown",
        reply_markup=kb,
    )

async def cmd_admin(update: Update, context: ContextTypes.DEFAULT_TYPE):
    if not is_admin(update.effective_user.id):
        await update.message.reply_text("❌ You are not an admin.")
        return
    await show_admin_panel(update, context)

async def cmd_cancel(update: Update, context: ContextTypes.DEFAULT_TYPE):
    action = context.user_data.pop("admin_action", None)
    context.user_data.pop("msg_target_id", None)
    context.user_data.pop("sched_bc_time", None)
    if action:
        if action in ("broadcast", "sched_bc_time", "sched_bc_msg"):
            kb = BROADCAST_KEYBOARD
        elif action in ("search_user", "msg_user_id", "msg_user_text", "check_history_uid", "full_user_info"):
            kb = USER_TOOLS_KEYBOARD
        elif action in ("ban", "unban"):
            kb = BAN_TOOLS_KEYBOARD
        elif action in ("set_delay", "set_limit", "set_welcome", "set_report"):
            kb = BOT_SETTINGS_KEYBOARD
        elif action in ("add_admin", "remove_admin"):
            kb = ADMIN_MGMT_KEYBOARD
        elif action in ("add_premium_id", "add_premium_days", "add_premium_limit", "remove_premium_id"):
            context.user_data.pop("prem_uid", None)
            context.user_data.pop("prem_td_secs", None)
            context.user_data.pop("prem_dur_label", None)
            kb = PREMIUM_KEYBOARD
        else:
            kb = ADMIN_KEYBOARD
        await update.message.reply_text(
            "❌ Cancelled.",
            reply_markup=kb if is_admin(update.effective_user.id) else ReplyKeyboardRemove(),
        )
    else:
        await update.message.reply_text("There are no active operations.")

async def cmd_connect(update: Update, context: ContextTypes.DEFAULT_TYPE):
    global is_connecting, is_connected, connected_chat_id, pending_pairing_phone
    user = update.effective_user
    register_user(user)
    if is_banned(user.id):
        await update.message.reply_text("🚫 You are banned from using this bot.")
        return
    if bot_maintenance_mode and not is_admin(user.id):
        await update.message.reply_text("🔧 *The bot is under maintenance.*\n\nPlease try again later.", parse_mode="Markdown")
        return

    own_mode = get_setting("user_own_wa_mode")
    is_user_mode = own_mode and not is_admin(user.id)

    if is_user_mode:
        if user_wa_connecting.get(user.id, False):
            await update.message.reply_text("⏳ Connecting, please wait...")
            return
        if user_wa_connected.get(user.id, False):
            await update.message.reply_text("✅ Your WhatsApp is already connected!\nSend a number or file.\nUse /disconnect to disconnect.")
            return
    else:
        if is_connecting:
            await update.message.reply_text("⏳ Connecting, please wait...")
            return
        if is_connected:
            await update.message.reply_text("✅ WhatsApp is already connected!\nSend a number or file.\nUse /disconnect to disconnect.")
            return

    args = " ".join(context.args or [])
    phone_arg = re.sub(r"\D", "", args)
    if len(phone_arg) >= 7:
        if is_user_mode:
            user_wa_connecting[user.id] = True
            user_session_dir = os.path.join(SESSION_DIR, f"user_{user.id}")
            shutil.rmtree(user_session_dir, ignore_errors=True)
            os.makedirs(user_session_dir, exist_ok=True)
        else:
            is_connecting = True
            connected_chat_id = update.effective_chat.id
            pending_pairing_phone = phone_arg
            shutil.rmtree(SESSION_DIR, ignore_errors=True)
            os.makedirs(SESSION_DIR, exist_ok=True)
        await update.message.reply_text(
            f"📲 *+{phone_arg}* A link request is being sent now...\n⏳ Please wait.",
            parse_mode="Markdown",
        )
        connect_uid = user.id if is_user_mode else None
        task = asyncio.create_task(start_whatsapp(context.application, True, phone_arg, user_id=connect_uid))
        _background_tasks.add(task)
        task.add_done_callback(_background_tasks.discard)
    else:
        keyboard = [
            [InlineKeyboardButton(
                "📷 Connect with QR code",
                callback_data=f"connect_qr{'_u' if is_user_mode else ''}",
                api_kwargs={"style": "success"},
            )],
            [InlineKeyboardButton(
                "🔑 Connect with phone number",
                callback_data="connect_phone",
                api_kwargs={"style": "primary"},
            )],
        ]
        await update.message.reply_text(
            "📲 *WhatsApp — Choose a connection method:*",
            parse_mode="Markdown",
            reply_markup=InlineKeyboardMarkup(keyboard),
        )

async def cmd_status(update: Update, context: ContextTypes.DEFAULT_TYPE):
    user = update.effective_user
    register_user(user)
    if is_banned(user.id):
        await update.message.reply_text("🚫 You are banned from using this bot.")
        return
    own_mode = get_setting("user_own_wa_mode")
    if own_mode and not is_admin(user.id):
        if user_wa_connected.get(user.id, False):
            await update.message.reply_text("✅ *Your WhatsApp is connected*\nSend a number or file.", parse_mode="Markdown")
        elif user_wa_connecting.get(user.id, False):
            await update.message.reply_text("⏳ *Connecting...*\nScan the QR code or enter the code.", parse_mode="Markdown")
        else:
            await update.message.reply_text("❌ *Your WhatsApp is not connected*\nUse /connect to connect your WhatsApp.", parse_mode="Markdown")
    else:
        if is_connected:
            await update.message.reply_text("✅ *WhatsApp is connected*\nSend a number or file.", parse_mode="Markdown")
        elif is_connecting:
            await update.message.reply_text("⏳ *Connecting...*\nScan the QR code or enter the code.", parse_mode="Markdown")
        else:
            await update.message.reply_text("❌ *WhatsApp is not connected*\nUse /connect to connect.", parse_mode="Markdown")

async def cmd_disconnect(update: Update, context: ContextTypes.DEFAULT_TYPE):
    global wa_bridge, is_connected, is_connecting, pending_pairing_phone
    user = update.effective_user
    register_user(user)
    if is_banned(user.id):
        await update.message.reply_text("🚫 You are banned from using this bot.")
        return
    own_mode = get_setting("user_own_wa_mode")
    if own_mode and not is_admin(user.id):
        bridge = user_wa_bridges.get(user.id)
        if bridge:
            try:
                await bridge.disconnect()
            except Exception:
                pass
            user_wa_bridges.pop(user.id, None)
        user_wa_connected[user.id] = False
        user_wa_connecting[user.id] = False
        user_session_dir = os.path.join(SESSION_DIR, f"user_{user.id}")
        shutil.rmtree(user_session_dir, ignore_errors=True)
        await update.message.reply_text("✅ Your WhatsApp connection is closed.\nUse /connect to reconnect.")
    else:
        if wa_bridge:
            try:
                await wa_bridge.disconnect()
            except Exception:
                pass
            wa_bridge = None
        is_connected = False
        is_connecting = False
        pending_pairing_phone = None
        shutil.rmtree(SESSION_DIR, ignore_errors=True)
        os.makedirs(SESSION_DIR, exist_ok=True)
        await update.message.reply_text("✅ WhatsApp connection is closed.\nUse /connect to reconnect.")

async def admin_toggle_user_wa_mode(update: Update, context: ContextTypes.DEFAULT_TYPE):
    current = get_setting("user_own_wa_mode")
    new_val = not current
    set_setting("user_own_wa_mode", new_val)
    status_txt = "🟢 On" if new_val else "🔴 Off"
    log_activity("user_wa_mode_toggle", update.effective_user.id, "ON" if new_val else "OFF")
    if new_val:
        detail = (
            "⚠️ Each user will connect their own WhatsApp account and check numbers independently.\n"
            "Users can connect their own WhatsApp with /connect."
        )
    else:
        detail = (
            "✅ All users will share one WhatsApp connection and can check numbers using it.\n"
            "The admin can connect WhatsApp with /connect, and it will work for everyone."
        )
    await update.message.reply_text(
        f"🔗 *User WhatsApp Mode Changed!*\n\n"
        f"Current Status: *{status_txt}*\n\n"
        f"{detail}",
        parse_mode="Markdown",
        reply_markup=BOT_SETTINGS_KEYBOARD,
    )

# ─── Callback handlers ─────────────────────────────────────────────────────────────
async def callback_connect_qr(update: Update, context: ContextTypes.DEFAULT_TYPE):
    global is_connecting, is_connected, connected_chat_id
    query = update.callback_query
    await query.answer()
    user_id_cb = update.effective_user.id
    is_user_mode_cb = query.data == "connect_qr_u"
    await query.edit_message_text("📷 *QR code method selected.*", parse_mode="Markdown")
    if is_user_mode_cb:
        if user_wa_connecting.get(user_id_cb, False) or user_wa_connected.get(user_id_cb, False):
            return
        user_wa_connecting[user_id_cb] = True
        user_session_dir = os.path.join(SESSION_DIR, f"user_{user_id_cb}")
        os.makedirs(user_session_dir, exist_ok=True)
        await query.message.reply_text("🔄 *Generating QR code...*\nPlease wait.", parse_mode="Markdown")
        task = asyncio.create_task(start_whatsapp(context.application, False, None, user_id=user_id_cb))
    else:
        if is_connecting or is_connected:
            return
        is_connecting = True
        connected_chat_id = update.effective_chat.id
        await query.message.reply_text("🔄 *Generating QR code...*\nPlease wait.", parse_mode="Markdown")
        task = asyncio.create_task(start_whatsapp(context.application, False, None))
    _background_tasks.add(task)
    task.add_done_callback(_background_tasks.discard)

async def callback_connect_phone(update: Update, context: ContextTypes.DEFAULT_TYPE):
    query = update.callback_query
    await query.answer()
    await query.edit_message_text(
        "🔑 *Connect with phone number*\n\n"
        "Send your WhatsApp number in the following format:\n\n"
        "`/connect 8801712345678`\n\n"
        "*(With country code, eg: Bangladesh= 880)*",
        parse_mode="Markdown",
    )

# ─── Message handlers ──────────────────────────────────────────────────────────────
async def handle_text(update: Update, context: ContextTypes.DEFAULT_TYPE):
    user = update.effective_user
    # Button labels are displayed in Mathematical Bold, but all existing
    # command/action comparisons use the original plain labels.
    text = _button_input_text(update.message.text or "")
    if text.startswith("/"):
        return
    register_user(user)

    # ── Admin button actions ──────────────────────────────────────────────────────
    if is_admin(user.id):
        if text == BTN_USERS:
            await admin_show_users(update, context); return
        elif text == BTN_STATS:
            await admin_stats(update, context); return
        elif text == BTN_BAN:
            await admin_ask_ban(update, context); return
        elif text == BTN_UNBAN:
            await admin_ask_unban(update, context); return
        elif text == BTN_BROADCAST:
            await admin_ask_broadcast(update, context); return
        elif text == BTN_FULL_USER_INFO:
            context.user_data["admin_action"] = "full_user_info"
            await update.message.reply_text(
                "👁 *Full User Info*\n\nEnter the user's Telegram ID:\n\nCancel: /cancel",
                parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD,
            ); return
        elif text == BTN_MSG_USER:
            await admin_ask_msg_user(update, context); return
        elif text == BTN_EXPORT:
            await admin_export_users(update, context); return
        elif text == BTN_BANNED_LIST:
            await admin_show_banned_list(update, context); return
        elif text == BTN_SCHED_BC:
            await admin_ask_scheduled_broadcast(update, context); return
        elif text == BTN_USER_DETAIL:
            await admin_ask_user_detail(update, context); return
        elif text == BTN_BOT_SETTINGS:
            await admin_bot_settings_menu(update, context); return
        elif text == BTN_ADMIN_MGMT:
            await admin_mgmt_menu(update, context); return
        elif text == BTN_ADD_ADMIN:
            await admin_ask_add_admin(update, context); return
        elif text == BTN_REMOVE_ADMIN:
            await admin_ask_remove_admin(update, context); return
        elif text == BTN_SET_DELAY:
            await admin_set_delay_ask(update, context); return
        elif text == BTN_SET_LIMIT:
            await admin_set_limit_ask(update, context); return
        elif text == BTN_SET_WELCOME:
            await admin_set_welcome_ask(update, context); return
        elif text == BTN_USER_WA_MODE:
            await admin_toggle_user_wa_mode(update, context); return
        elif text == BTN_BROADCAST_CLOSED:
            await update.message.reply_text("📢 *Broadcast Menu*\nChoose an option from the buttons below:", parse_mode="Markdown", reply_markup=BROADCAST_KEYBOARD); return
        elif text == BTN_USER_TOOLS_CLOSED:
            await update.message.reply_text("👤 *User Tools Menu*\nChoose an option from the buttons below:", parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD); return
        elif text == BTN_BAN_TOOLS_CLOSED:
            await update.message.reply_text("🔐 *Ban Tools Menu*\nChoose an option from the buttons below:", parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD); return
        elif text == BTN_PREMIUM_MGMT:
            await admin_premium_menu(update, context); return
        elif text == BTN_ADD_PREMIUM:
            await admin_ask_add_premium(update, context); return
        elif text == BTN_REMOVE_PREMIUM:
            await admin_ask_remove_premium(update, context); return
        elif text == BTN_LIST_PREMIUM:
            await admin_list_premium(update, context); return
        elif text == BTN_BACK:
            await update.message.reply_text("🔙 *Returned to the main menu.*", parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD); return

        # ── Admin input actions ───────────────────────────────────────────────────
        action = context.user_data.get("admin_action")

        if action == "broadcast":
            context.user_data.pop("admin_action", None)
            progress = await update.message.reply_text("📢 *Broadcast is starting...*", parse_mode="Markdown")
            sent, failed = await do_broadcast(context.application, update.message, user.id)
            log_activity("broadcast", user.id, f"sent={sent}, failed={failed}")
            await progress.edit_text(f"✅ *Broadcast done!*\n\n✉️ Sent: *{sent}*\n❌ Failed: *{failed}*", parse_mode="Markdown"); return

        elif action == "ban":
            uid_str = re.sub(r"\D", "", text.strip())
            if not uid_str:
                await update.message.reply_text("❌ Enter a valid user ID.\nExample:`123456789`", parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD); return
            context.user_data.pop("admin_action", None)
            await do_ban(int(uid_str), update); return

        elif action == "unban":
            uid_str = re.sub(r"\D", "", text.strip())
            if not uid_str:
                await update.message.reply_text("❌ Enter a valid user ID.\nExample:`123456789`", parse_mode="Markdown", reply_markup=BAN_TOOLS_KEYBOARD); return
            context.user_data.pop("admin_action", None)
            await do_unban(int(uid_str), update); return

        elif action == "search_user":
            context.user_data.pop("admin_action", None)
            results = do_search_user(text)
            if not results:
                await update.message.reply_text(f"🔍 No users were found matching *'{text}'*", parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD); return
            lines = [f"🔍 *Search Results ({len(results)} users):*\n━━━━━━━━━━━━━━━━━━━━━"]
            for u in results:
                status = "🚫 Banned" if u.get("banned") else "✅ Active"
                username = f"@{u['username']}" if u.get("username") else "—"
                lines.append(f"🆔 `{u['id']}`\n👤 {u['name']} ({username})\n📌 Status: {status}\n📅 Joined: {u.get('joined','—')[:10]}\n━━━━━━━━━━━━━━━━━")
            for chunk in _split_chunks("\n".join(lines)):
                await update.message.reply_text(chunk, parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD)
            return

        elif action == "msg_user_id":
            uid_str = re.sub(r"\D", "", text.strip())
            if not uid_str:
                await update.message.reply_text("❌ Enter a valid user ID.\nExample:`123456789`", parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD); return
            context.user_data["admin_action"] = "msg_user_text"
            context.user_data["msg_target_id"] = int(uid_str)
            await update.message.reply_text(f"💬 Enter the message to send to user `{uid_str}`:\n\nTo cancel, use /cancel", parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD); return

        elif action == "msg_user_text":
            target_id = context.user_data.pop("msg_target_id", None)
            context.user_data.pop("admin_action", None)
            if not target_id:
                await update.message.reply_text("❌ User ID not found.", reply_markup=USER_TOOLS_KEYBOARD); return
            try:
                await context.bot.send_message(chat_id=target_id, text=f"📩 *Message from Admin:*\n\n{text}", parse_mode="Markdown")
                log_activity("msg_user", user.id, f"sent to {target_id}")
                await update.message.reply_text(f"✅ Message sent to user `{target_id}`.", parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD)
            except Exception as e:
                await update.message.reply_text(f"❌ Message could not be sent.\nError: {e}", reply_markup=USER_TOOLS_KEYBOARD)
            return

        elif action == "sched_bc_time":
            time_str = text.strip()
            try:
                send_at = datetime.strptime(time_str, "%Y-%m-%d %H:%M")
                if send_at <= datetime.now():
                    await update.message.reply_text("❌ The time must be in the future!\nExample:`2026-03-19 15:30`", parse_mode="Markdown", reply_markup=BROADCAST_KEYBOARD); return
            except ValueError:
                await update.message.reply_text("❌ The time format is invalid!\nCorrect format:`YYYY-MM-DD HH:MM`", parse_mode="Markdown", reply_markup=BROADCAST_KEYBOARD); return
            context.user_data["admin_action"] = "sched_bc_msg"
            context.user_data["sched_bc_time"] = send_at.isoformat()
            await update.message.reply_text(f"✅ Scheduled for `{time_str}`.\n\nEnter the broadcast message:\n\nTo cancel, use /cancel", parse_mode="Markdown", reply_markup=BROADCAST_KEYBOARD); return

        elif action == "sched_bc_msg":
            send_at = context.user_data.pop("sched_bc_time", None)
            context.user_data.pop("admin_action", None)
            if not send_at:
                await update.message.reply_text("❌ Time not found.", reply_markup=BROADCAST_KEYBOARD); return
            add_scheduled_broadcast(send_at, text, user.id)
            log_activity("scheduled_broadcast", user.id, f"scheduled for {send_at}")
            formatted_time = send_at[:16].replace("T", " ")
            await update.message.reply_text(
                f"✅ *Scheduled Broadcast Created!*\n\n🕐 Time: `{formatted_time}`\n📝 Message: {text[:100]}{'...' if len(text) > 100 else ''}",
                parse_mode="Markdown", reply_markup=BROADCAST_KEYBOARD,
            ); return

        elif action == "check_history_uid":
            uid_str = re.sub(r"\D", "", text.strip())
            context.user_data.pop("admin_action", None)
            if not uid_str:
                await update.message.reply_text("❌ Enter a valid user ID.", reply_markup=USER_TOOLS_KEYBOARD); return
            uid_int = int(uid_str)
            u = _load_users().get(uid_str, {})
            name = u.get("name", f"User {uid_str}")
            username = f"@{u['username']}" if u.get("username") else "—"
            history = get_user_check_history(uid_int)
            total_all = get_total_check_count(uid_int)
            today_count = get_today_check_count(uid_int)
            last_res = get_last_results(uid_int)
            lines = [
                f"🔍 *User details*\n━━━━━━━━━━━━━━━━━━━━━",
                f"🆔 ID: `{uid_str}`",
                f"👤 Name: *{name}*",
                f"📱 Username: {username}",
                f"📅 Joined: {u.get('joined','—')[:10]}",
                f"📌 Status: {'🚫 Banned' if u.get('banned') else '✅ Active'}",
                f"👑 Admin: {'✅ Yes' if is_admin(uid_int) else '❌ No'}",
                f"━━━━━━━━━━━━━━━━━━━━━",
                f"🔍 Total checks: *{total_all}*",
                f"📆 Today's checks: *{today_count}*",
            ]
            if last_res:
                lines.append(f"🕐 Last check: {last_res.get('checked_at','—')[:16].replace('T',' ')}")
                lines.append(f"✅ Has WhatsApp: *{len(last_res.get('has_wa',[]))}*")
                lines.append(f"❌ No WhatsApp: *{len(last_res.get('no_wa',[]))}*")
            if history:
                lines.append("\n📋 *Last 5 Checks:*")
                for e in history[:5]:
                    t = e.get("time", "")[:16].replace("T", " ")
                    lines.append(f"• {t} — Total: {e['total']} | ✅ {e['has_wa']} ❌ {e['no_wa']}")
            await update.message.reply_text("\n".join(lines), parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD); return

        elif action == "full_user_info":
            uid_str = re.sub(r"\D", "", text.strip())
            context.user_data.pop("admin_action", None)
            if not uid_str:
                await update.message.reply_text("❌ Invalid user ID.", reply_markup=USER_TOOLS_KEYBOARD); return
            uid_int = int(uid_str)
            u = _load_users().get(uid_str, {})
            if not u:
                await update.message.reply_text(f"❌ User `{uid_str}` not found.", parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD); return
            name = u.get("name", f"User {uid_str}")
            username = f"@{u['username']}" if u.get("username") else "—"
            history = get_user_check_history(uid_int)
            total_all = get_total_check_count(uid_int)
            today_count = get_today_check_count(uid_int)
            last_res = get_last_results(uid_int)
            prem = get_premium(uid_int)
            prem_status = "❌ No Premium"
            if prem:
                exp = prem.get("expires_at","")[:10]
                dlim = prem.get("daily_limit",0)
                active = is_premium(uid_int)
                prem_status = f"{'✅ Active' if active else '❌ Expired'} (until {exp}, {dlim}/day)"
            lines = [
                f"👁 *Full User Info*\n━━━━━━━━━━━━━━━━━━━━━",
                f"🆔 *ID:* `{uid_str}`",
                f"👤 *Name:* {name}",
                f"📱 *Username:* {username}",
                f"📅 *Joined:* {u.get('joined','—')[:10]}",
                f"📌 *Status:* {'🚫 Banned' if u.get('banned') else '✅ Active'}",
                f"👑 *Admin:* {'✅ Yes' if is_admin(uid_int) else '❌ No'}",
                f"⭐ *Premium:* {prem_status}",
                f"━━━━━━━━━━━━━━━━━━━━━",
                f"🔢 *Total Checks:* {total_all}",
                f"📆 *Today's Checks:* {today_count}",
            ]
            if last_res:
                lines.append(f"🕐 *Last Check:* {last_res.get('checked_at','—')[:16].replace('T',' ')}")
                lines.append(f"✅ *Last — Has WA:* {len(last_res.get('has_wa',[]))}")
                lines.append(f"❌ *Last — No WA:* {len(last_res.get('no_wa',[]))}")
            if history:
                lines.append("\n📋 *Recent 5 Checks:*")
                for e in history[:5]:
                    t = e.get("time", "")[:16].replace("T", " ")
                    lines.append(f"• {t} — total {e['total']} | ✅ {e['has_wa']} ❌ {e['no_wa']}")
            await update.message.reply_text("\n".join(lines), parse_mode="Markdown", reply_markup=USER_TOOLS_KEYBOARD); return

        elif action == "set_pin_msg":
            context.user_data.pop("admin_action", None)
            if text.strip().lower() == "clear":
                set_setting("pin_message", "")
                await update.message.reply_text("✅ Pin message deleted.", reply_markup=ADMIN_KEYBOARD)
            else:
                set_setting("pin_message", text.strip())
                await update.message.reply_text(f"✅ *Pin message set!*\n\n📌 {text.strip()}", parse_mode="Markdown", reply_markup=ADMIN_KEYBOARD)
            log_activity("set_pin_msg", user.id, text[:50]); return

        elif action == "set_delay":
            context.user_data.pop("admin_action", None)
            try:
                val = float(text.strip())
                if val < 0.5 or val > 30:
                    await update.message.reply_text("❌ Delay must be between 0.5 and 30 seconds.", reply_markup=BOT_SETTINGS_KEYBOARD); return
                set_setting("delay", val)
                log_activity("set_delay", user.id, str(val))
                await update.message.reply_text(f"✅ *Delay set to: {val} seconds*", parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD)
            except ValueError:
                await update.message.reply_text("❌ Enter a valid number. For example: `2.5`", parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD)
            return

        elif action == "set_limit":
            context.user_data.pop("admin_action", None)
            try:
                val = int(text.strip())
                if val < 0:
                    await update.message.reply_text("❌ Limit must be 0 or greater.", reply_markup=BOT_SETTINGS_KEYBOARD); return
                set_setting("check_limit", val)
                limit_txt = f"{val}T" if val > 0 else "unlimited"
                log_activity("set_limit", user.id, str(val))
                await update.message.reply_text(f"✅ *Daily Check Limit: {limit_txt}*", parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD)
            except ValueError:
                await update.message.reply_text("❌ Enter a valid number.", reply_markup=BOT_SETTINGS_KEYBOARD)
            return

        elif action == "set_welcome":
            context.user_data.pop("admin_action", None)
            if text.strip().lower() == "clear":
                set_setting("welcome_message", "")
                await update.message.reply_text("✅ Welcome message deleted.", reply_markup=BOT_SETTINGS_KEYBOARD)
            else:
                set_setting("welcome_message", text.strip())
                await update.message.reply_text("✅ *Welcome message set!*", parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD)
            log_activity("set_welcome", user.id, text[:50]); return

        elif action == "set_report":
            context.user_data.pop("admin_action", None)
            if text.strip().lower() == "off":
                set_setting("daily_report_enabled", False)
                await update.message.reply_text("✅ *Daily report disabled.*", parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD)
            else:
                try:
                    hour = int(text.strip())
                    if hour < 0 or hour > 23:
                        await update.message.reply_text("❌ Enter a number between 0 and 23.", reply_markup=BOT_SETTINGS_KEYBOARD); return
                    set_setting("daily_report_enabled", True)
                    set_setting("daily_report_hour", hour)
                    log_activity("set_report", user.id, f"hour={hour}")
                    await update.message.reply_text(f"✅ *Daily report enabled! It will be sent every day at {hour}:00.*", parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD)
                except ValueError:
                    await update.message.reply_text("❌ Enter a number from 0 to 23, or type `off`.", parse_mode="Markdown", reply_markup=BOT_SETTINGS_KEYBOARD)
            return

        elif action == "add_admin":
            uid_str = re.sub(r"\D", "", text.strip())
            context.user_data.pop("admin_action", None)
            if not uid_str:
                await update.message.reply_text("❌ Enter a valid Telegram ID.", reply_markup=ADMIN_MGMT_KEYBOARD); return
            uid_int = int(uid_str)
            add_admin(uid_int)
            u = _load_users().get(uid_str, {})
            name = u.get("name", f"ID: {uid_str}")
            log_activity("add_admin", user.id, f"added {uid_int} ({name})")
            await update.message.reply_text(f"✅ *{name}* (`{uid_str}`) is now an admin.", parse_mode="Markdown", reply_markup=ADMIN_MGMT_KEYBOARD); return

        elif action == "remove_admin":
            uid_str = re.sub(r"\D", "", text.strip())
            context.user_data.pop("admin_action", None)
            if not uid_str:
                await update.message.reply_text("❌ Enter a valid Telegram ID.", reply_markup=ADMIN_MGMT_KEYBOARD); return
            uid_int = int(uid_str)
            if uid_int in HARDCODED_ADMIN_IDS:
                await update.message.reply_text("❌ This admin cannot be removed (root admin).", reply_markup=ADMIN_MGMT_KEYBOARD); return
            success = remove_admin(uid_int)
            if success:
                u = _load_users().get(uid_str, {})
                name = u.get("name", f"ID: {uid_str}")
                log_activity("remove_admin", user.id, f"removed {uid_int} ({name})")
                await update.message.reply_text(f"✅ *{name}* (`{uid_str}`) was removed as an admin.", parse_mode="Markdown", reply_markup=ADMIN_MGMT_KEYBOARD)
            else:
                await update.message.reply_text(f"❌ `{uid_str}` is not an admin.", parse_mode="Markdown", reply_markup=ADMIN_MGMT_KEYBOARD)
            return

        elif action == "add_premium_id":
            uid_str = re.sub(r"\D", "", text.strip())
            if not uid_str:
                await update.message.reply_text("❌ Enter a valid Telegram ID.\nExample:`123456789`", parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD); return
            context.user_data["admin_action"] = "add_premium_days"
            context.user_data["prem_uid"] = int(uid_str)
            await update.message.reply_text(
                f"✅ User ID: `{uid_str}`\n\n"
                f"⏱ *Enter Term:*\n\n"
                f"📌 Format: `[months]m [days]d [hours]h [seconds]s`\n\n"
                f"Example:\n"
                f"• `1m` — 1 month\n"
                f"• `30d` — 30 days\n"
                f"• `1m 15d` — 1 month 15 days\n"
                f"• `2h 30s` — 2 hours 30 seconds\n"
                f"• `1m 15d 2h 30s` — all together\n"
                f"• `30` — numbers only = 30 days\n\n"
                f"To cancel, use /cancel",
                parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD,
            ); return

        elif action == "add_premium_days":
            td = parse_premium_duration(text.strip())
            if td is None:
                await update.message.reply_text(
                    "❌ Enter a valid duration.\n\nExample:`1m`, `30d`, `1m 15d`, `2h 30s`",
                    parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD,
                ); return
            dur_label = format_premium_duration(td)
            context.user_data["admin_action"] = "add_premium_limit"
            context.user_data["prem_td_secs"] = int(td.total_seconds())
            context.user_data["prem_dur_label"] = dur_label
            await update.message.reply_text(
                f"✅ Duration: *{dur_label}*\n\n"
                f"Now enter the daily check limit:\n"
                f"(e.g., `500` means 500 checks per day)\n\n"
                f"To cancel, use /cancel",
                parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD,
            ); return

        elif action == "add_premium_limit":
            lim_str = re.sub(r"\D", "", text.strip())
            if not lim_str or int(lim_str) < 1:
                await update.message.reply_text("❌ Enter a valid limit (e.g., `500`).", parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD); return
            context.user_data.pop("admin_action", None)
            uid_int = context.user_data.pop("prem_uid", None)
            td_secs = context.user_data.pop("prem_td_secs", None)
            dur_label = context.user_data.pop("prem_dur_label", "")
            limit_int = int(lim_str)
            if not uid_int or not td_secs:
                await update.message.reply_text("❌ Data not found. Please try again.", reply_markup=PREMIUM_KEYBOARD); return
            duration_td = timedelta(seconds=td_secs)
            expires_date = (datetime.now() + duration_td).strftime("%Y-%m-%d %H:%M")
            add_premium(uid_int, duration_td, limit_int, user.id, dur_label)
            u = _load_users().get(str(uid_int), {})
            name = u.get("name", f"User {uid_int}")
            username_str = f"@{u['username']}" if u.get("username") else "—"
            log_activity("add_premium", user.id, f"uid={uid_int}, dur={dur_label}, limit={limit_int}")
            await update.message.reply_text(
                f"⭐ *Premium Access Granted!*\n━━━━━━━━━━━━━━━━━━━━━\n"
                f"🆔 ID: `{uid_int}`\n"
                f"👤 Name: *{name}*\n"
                f"📱 Username: {username_str}\n"
                f"⏱ Duration: *{dur_label}*\n"
                f"📅 Expires: {expires_date}\n"
                f"🔢 Daily Limit: *{limit_int}*\n"
                f"━━━━━━━━━━━━━━━━━━━━━",
                parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD,
            )
            try:
                await context.bot.send_message(
                    chat_id=uid_int,
                    text=(
                        f"🎉 *Congratulations! Premium access granted!*\n\n"
                        f"⭐ *Premium Benefits:*\n"
                        f"⏱ Duration: *{dur_label}*\n"
                        f"📅 Expires: {expires_date}\n"
                        f"🔢 Daily Check Limit: *{limit_int}*\n\n"
                        f"You can now check up to *{limit_int}* numbers per day.\n"
                        f"To view your limit, tap the 📊 My Limit button."
                    ),
                    parse_mode="Markdown",
                )
            except Exception:
                pass
            return

        elif action == "remove_premium_id":
            uid_str = re.sub(r"\D", "", text.strip())
            context.user_data.pop("admin_action", None)
            if not uid_str:
                await update.message.reply_text("❌ Enter a valid Telegram ID.", reply_markup=PREMIUM_KEYBOARD); return
            uid_int = int(uid_str)
            success = remove_premium(uid_int)
            if success:
                u = _load_users().get(uid_str, {})
                name = u.get("name", f"User {uid_str}")
                log_activity("remove_premium", user.id, f"removed {uid_int} ({name})")
                await update.message.reply_text(
                    f"✅ *{name}* (`{uid_str}`) of Premium access has been removed.",
                    parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD,
                )
                try:
                    await context.bot.send_message(
                        chat_id=uid_int,
                        text="⚠️ Your Premium access was removed by an admin.",
                        parse_mode="Markdown",
                    )
                except Exception:
                    pass
            else:
                await update.message.reply_text(f"❌ Premium user `{uid_str}` not found.", parse_mode="Markdown", reply_markup=PREMIUM_KEYBOARD)
            return

    # ── User panel buttons ────────────────────────────────────────────────────────
    if text == BTN_CONNECT_WA:
        await cmd_connect(update, context); return

    if text == BTN_ALL_NUMBER_FILE:
        await update.message.reply_text(
            "📁 *All Number File*\n\nGet number lists from our official channel:",
            parse_mode="Markdown",
            reply_markup=InlineKeyboardMarkup([
                [InlineKeyboardButton("📁 All Number File", url="https://t.me/SXNumberhub", api_kwargs={"style": "primary"})]
            ]),
        )
        return

    if text == BTN_MY_LIMIT:
        USER_DAILY_LIMIT = 100
        check_limit = int(get_setting("check_limit") or USER_DAILY_LIMIT)
        prem_limit = get_premium_daily_limit(user.id)
        prem_data = get_premium(user.id)
        if prem_limit is not None:
            effective_limit = prem_limit if prem_limit > 0 else 999999
        else:
            effective_limit = check_limit if check_limit > 0 else USER_DAILY_LIMIT
        today_count = get_today_check_count(user.id)
        remaining = max(0, effective_limit - today_count)
        # Build premium badge header
        if prem_data and is_premium(user.id):
            expires_str = prem_data.get("expires_at", "")[:10]
            premium_header = f"⭐ *Premium Member*\n📅 Duration: {expires_str}\n🔢 Daily Limit: *{effective_limit}*\n\n"
        else:
            premium_header = ""
        admin_buttons = InlineKeyboardMarkup([
            [
                InlineKeyboardButton("⚡ Fast Admin", url="https://t.me/Limonff143", api_kwargs={"style": "primary"}),
                InlineKeyboardButton("🔰 Second Admin", url="https://t.me/saikatff143", api_kwargs={"style": "primary"}),
            ]
        ])
        if remaining == 0:
            await update.message.reply_text(
                premium_header + ui(user.id, "limit_done", limit=effective_limit, used=today_count),
                parse_mode="Markdown",
                reply_markup=admin_buttons,
            )
        else:
            await update.message.reply_text(
                premium_header + ui(user.id, "limit_ok", limit=effective_limit, used=today_count, remaining=remaining),
                parse_mode="Markdown",
                reply_markup=USER_KEYBOARD,
            )
        return

    if text == BTN_DOWNLOAD_RESULTS:
        last = get_last_results(user.id)
        if not last:
            await update.message.reply_text(
                ui(user.id, "no_results"),
                reply_markup=USER_KEYBOARD,
            )
            return
        has_wa = last.get("has_wa", [])
        no_wa = last.get("no_wa", [])
        checked_at = last.get("checked_at", "")[:16].replace("T", " ")
        await update.message.reply_text(
            ui(user.id, "dl_caption", time=checked_at, has=len(has_wa), no=len(no_wa)),
            parse_mode="Markdown",
            reply_markup=USER_KEYBOARD,
        )
        ts = int(time.time())
        if has_wa:
            has_buf = io.BytesIO("\n".join(f"+{n}" for n in has_wa).encode("utf-8"))
            await update.message.reply_document(
                document=InputFile(has_buf, filename=f"has_whatsapp_{ts}.txt"),
                caption=ui(user.id, "has_wa_caption", count=len(has_wa)),
            )
        if no_wa:
            no_buf = io.BytesIO("\n".join(f"+{n}" for n in no_wa).encode("utf-8"))
            await update.message.reply_document(
                document=InputFile(no_buf, filename=f"no_whatsapp_{ts}.txt"),
                caption=ui(user.id, "no_wa_caption", count=len(no_wa)),
            )
        return

    if text == BTN_HOW_TO_USE:
        await cmd_help(update, context)
        return

    # ── Maintenance / ban check ───────────────────────────────────────────────────
    if bot_maintenance_mode and not is_admin(user.id):
        await update.message.reply_text("🔧 *The bot is under maintenance.*\n\nPlease try again later.", parse_mode="Markdown")
        return
    if is_banned(user.id):
        await update.message.reply_text("🚫 You are banned from using this bot.")
        return

    # ── Phone number check ────────────────────────────────────────────────────────
    numbers = parse_numbers(text)
    if not numbers:
        await update.message.reply_text(
            "❌ No valid number found.\nInclude country code (e.g. 8801XXXXXXXXX)\nSee /help"
        )
        return
    await process_numbers(update, context, numbers)

async def handle_media_for_broadcast(update: Update, context: ContextTypes.DEFAULT_TYPE):
    user = update.effective_user
    if not is_admin(user.id):
        return
    action = context.user_data.get("admin_action")
    if action != "broadcast":
        return
    context.user_data.pop("admin_action", None)
    progress = await update.message.reply_text("📢 *Broadcast is starting...*", parse_mode="Markdown")
    sent, failed = await do_broadcast(context.application, update.message, user.id)
    log_activity("broadcast", user.id, f"sent={sent}, failed={failed}")
    await progress.edit_text(
        f"✅ *Broadcast done!*\n\n✉️ Sent: *{sent}*\n❌ Failed: *{failed}*",
        parse_mode="Markdown",
    )

async def handle_document(update: Update, context: ContextTypes.DEFAULT_TYPE):
    user = update.effective_user
    register_user(user)
    if is_admin(user.id) and context.user_data.get("admin_action") == "broadcast":
        await handle_media_for_broadcast(update, context)
        return
    if bot_maintenance_mode and not is_admin(user.id):
        await update.message.reply_text("🔧 *The bot is under maintenance.*\n\nPlease try again later.", parse_mode="Markdown")
        return
    if is_banned(user.id):
        await update.message.reply_text("🚫 You are banned from using this bot.")
        return
    doc = update.message.document
    filename = doc.file_name or "file"
    allowed = [".txt", ".xlsx", ".xls", ".csv"]
    if not any(filename.lower().endswith(ext) for ext in allowed):
        await update.message.reply_text("❌ Please send a .txt, .xlsx, .xls, or .csv file.")
        return
    loading_msg = await update.message.reply_text("⬇️ Downloading file...")
    try:
        tg_file = await context.bot.get_file(doc.file_id)
        buf = io.BytesIO()
        await tg_file.download_to_memory(buf)
        data = buf.getvalue()
        numbers = parse_file(data, filename)
        await context.bot.edit_message_text(
            chat_id=update.effective_chat.id,
            message_id=loading_msg.message_id,
            text=(
                f"📁 Found *{len(numbers)} numbers* in the file."
                if numbers
                else "❌ No numbers found in the file."
            ),
            parse_mode="Markdown",
        )
        if not numbers:
            return
        await process_numbers(update, context, numbers)
    except Exception as e:
        logger.error(f"File error: {e}")
        await update.message.reply_text("❌ There was a problem processing the file.")

# ─── Entry point ───────────────────────────────────────────────────────────────────
def main():
    _init_all_caches()

    app = (
        Application.builder()
        .token(TOKEN)
        .concurrent_updates(True)
        .connection_pool_size(128)
        .read_timeout(60)
        .write_timeout(60)
        .connect_timeout(30)
        .pool_timeout(60)
        .get_updates_connection_pool_size(16)
        .build()
    )

    app.add_handler(CommandHandler("start", cmd_start))
    app.add_handler(CommandHandler("menu", cmd_menu))
    app.add_handler(CommandHandler("help", cmd_help))
    app.add_handler(CommandHandler("admin", cmd_admin))
    app.add_handler(CommandHandler("cancel", cmd_cancel))
    app.add_handler(CommandHandler("connect", cmd_connect))
    app.add_handler(CommandHandler("status", cmd_status))
    app.add_handler(CommandHandler("disconnect", cmd_disconnect))

    app.add_handler(CallbackQueryHandler(callback_connect_qr, pattern="^connect_qr(_u)?$"))
    app.add_handler(CallbackQueryHandler(callback_connect_phone, pattern="^connect_phone$"))

    app.add_handler(MessageHandler(
        filters.PHOTO | filters.VIDEO | filters.AUDIO | filters.VOICE | filters.ANIMATION,
        handle_media_for_broadcast,
    ))
    app.add_handler(MessageHandler(filters.Document.ALL, handle_document))
    app.add_handler(MessageHandler(filters.TEXT & ~filters.COMMAND, handle_text))

    async def post_init(application: Application):
        await application.bot.set_my_commands([
            ("start", "Start the bot"),
            ("menu", "Open the user panel"),
        ])
        for coro in [
            _scheduled_broadcast_runner(application),
            _daily_report_runner(application),
            _premium_expiry_checker(application),
        ]:
            task = asyncio.create_task(coro)
            _background_tasks.add(task)
            task.add_done_callback(_background_tasks.discard)

    app.post_init = post_init

    print("✅ Telegram bot launched!")
    app.run_polling(allowed_updates=Update.ALL_TYPES)


if __name__ == "__main__":
    main()

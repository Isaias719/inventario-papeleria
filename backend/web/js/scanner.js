/**
 * Motor de Lector de Códigos de Barras Externo para navegador.
 *
 * Soporta dos modos reales de escáneres USB / Bluetooth:
 * 1) HID Keyboard Wedge (modo teclado, Plug & Play en la mayoría de lectores):
 *    - Captura lecturas en el campo dedicado (#scanner-input) al presionar Enter/Tab.
 *    - Captura ráfagas globales de teclado (< 85ms entre teclas, >= 3 caracteres + Enter)
 *      incluso cuando el usuario no hizo clic en ningún campo.
 *    - Respeta campos de formularios normales y da soporte especial a inputs marcados con
 *      data-scanner-field="true" (como el código de barras al crear/editar producto).
 * 2) Web Serial API (Chrome/Edge): para lectores configurados en modo puerto COM / RS-232.
 */

const STORAGE_SOUND = "libretita_scanner_sound";
const STORAGE_AUTOFOCUS = "libretita_scanner_autofocus";

export class ScannerManager {
  constructor({ onScan, onSerialStatusChange } = {}) {
    this.onScan = onScan;
    this.onSerialStatusChange = onSerialStatusChange;

    this.soundEnabled = localStorage.getItem(STORAGE_SOUND) !== "false";
    this.autoFocusEnabled = localStorage.getItem(STORAGE_AUTOFOCUS) !== "false";

    this.dedicatedInput = null;
    this.enabled = false;

    // Estado del detector global de ráfagas HID
    this._buffer = "";
    this._lastTime = 0;
    this._resetTimer = null;

    // Estado Web Serial
    this._serialPort = null;
    this._serialReader = null;
    this._serialKeepReading = false;

    // AudioContext para feedback sonoro
    this._audioCtx = null;

    this._onKeyDownBound = this._handleGlobalKeyDown.bind(this);
  }

  attachInput(inputEl) {
    this.dedicatedInput = inputEl;
    if (!inputEl) return;

    inputEl.addEventListener("keydown", (e) => {
      const isScanEnd =
        e.key === "Enter" ||
        e.key === "Tab" ||
        (e.ctrlKey && (e.key.toLowerCase() === "j" || e.key.toLowerCase() === "m"));

      if (isScanEnd) {
        const val = inputEl.value.trim();
        if (val || e.ctrlKey) {
          e.preventDefault();
        }
        if (val) {
          inputEl.value = "";
          this._emit(val, "input");
        }
      }
    });
  }

  start() {
    if (this.enabled) return;
    this.enabled = true;
    document.addEventListener("keydown", this._onKeyDownBound, true);
  }

  stop() {
    this.enabled = false;
    document.removeEventListener("keydown", this._onKeyDownBound, true);
    this._clearBuffer();
  }

  setSoundEnabled(val) {
    this.soundEnabled = Boolean(val);
    localStorage.setItem(STORAGE_SOUND, String(this.soundEnabled));
  }

  setAutoFocusEnabled(val) {
    this.autoFocusEnabled = Boolean(val);
    localStorage.setItem(STORAGE_AUTOFOCUS, String(this.autoFocusEnabled));
  }

  focusInputIfAllowed() {
    if (!this.enabled || !this.autoFocusEnabled || !this.dedicatedInput) return;
    // No robar foco si hay un modal abierto o si el usuario está editando otro campo
    if (document.querySelector(".modal-backdrop:not(.hidden)")) return;
    const active = document.activeElement;
    if (active && active !== document.body && this._isEditable(active) && active !== this.dedicatedInput) {
      return;
    }
    this.dedicatedInput.focus({ preventScroll: true });
  }

  forceFocusInput() {
    if (!this.dedicatedInput) return;
    this.dedicatedInput.focus({ preventScroll: true });
    this.dedicatedInput.select();
  }

  isSerialSupported() {
    return typeof navigator !== "undefined" && "serial" in navigator;
  }

  isSerialConnected() {
    return Boolean(this._serialPort);
  }

  async toggleSerial(baudRate = 9600) {
    if (this._serialPort) {
      await this.disconnectSerial();
      return false;
    }
    return this.connectSerial(baudRate);
  }

  async connectSerial(baudRate = 9600) {
    if (!this.isSerialSupported()) {
      throw new Error("Tu navegador no soporta Web Serial API. Usa Chrome o Edge, o deja el lector en modo teclado USB (HID).");
    }
    const port = await navigator.serial.requestPort();
    await port.open({ baudRate });
    this._serialPort = port;
    this._serialKeepReading = true;
    this._notifySerial(true, `Puerto Serial conectado (${baudRate} bps)`);
    this._readSerialLoop(port);
    return true;
  }

  async disconnectSerial() {
    this._serialKeepReading = false;
    try {
      if (this._serialReader) {
        await this._serialReader.cancel();
      }
    } catch {
      // Ignorar error al cerrar lector
    }
    try {
      if (this._serialPort) {
        await this._serialPort.close();
      }
    } catch {
      // Ignorar error al cerrar puerto
    }
    this._serialReader = null;
    this._serialPort = null;
    this._notifySerial(false, "Desconectado");
  }

  async _readSerialLoop(port) {
    const decoder = new TextDecoderStream();
    const pipePromise = port.readable.pipeTo(decoder.writable).catch(() => {});
    const reader = decoder.readable.getReader();
    this._serialReader = reader;

    let acc = "";
    try {
      while (this._serialKeepReading) {
        const { value, done } = await reader.read();
        if (done) break;
        if (!value) continue;
        acc += value;
        const lines = acc.split(/[\r\n]+/);
        acc = lines.pop() || "";
        for (const line of lines) {
          const code = line.trim();
          if (code.length >= 2) {
            this._emit(code, "serial");
          }
        }
      }
    } catch {
      // El lector USB fue desconectado físicamente
    } finally {
      try {
        reader.releaseLock();
      } catch {
        // noop
      }
      await pipePromise;
      if (this._serialPort === port) {
        this._serialPort = null;
        this._serialReader = null;
        this._serialKeepReading = false;
        this._notifySerial(false, "Desconectado");
      }
    }
  }

  _notifySerial(connected, label) {
    if (typeof this.onSerialStatusChange === "function") {
      this.onSerialStatusChange({ connected, label });
    }
  }

  _handleGlobalKeyDown(e) {
    if (!this.enabled) return;

    const target = e.target;
    const isCtrlSuffix =
      e.ctrlKey && !e.altKey && !e.metaKey &&
      (e.key.toLowerCase() === "j" || e.key.toLowerCase() === "m");

    // 1) Si el foco está en el campo dedicado del escáner, lo maneja su propio listener
    if (this.dedicatedInput && target === this.dedicatedInput) {
      return;
    }

    // 2) Si está en un campo de código de barras de un formulario, evitar submit/Ctrl+J al escanear
    if (target && target.dataset && target.dataset.scannerField === "true") {
      if (e.key === "Enter" || isCtrlSuffix) {
        e.preventDefault();
        target.value = target.value.trim();
        if (target.value) this.beep("ok");
      }
      return;
    }

    if ((e.ctrlKey && !isCtrlSuffix) || e.altKey || e.metaKey) return;

    // 3) Si el usuario está escribiendo en otro input/textarea/select normal, no interceptar
    if (this._isEditable(target)) {
      return;
    }

    // 4) Si hay un modal abierto, ignorar captura global
    if (document.querySelector(".modal-backdrop:not(.hidden)")) {
      return;
    }

    const now = performance.now();
    const delta = now - this._lastTime;

    if (e.key === "Enter" || e.key === "Tab" || isCtrlSuffix) {
      if (this._buffer.length >= 3 && delta <= 150) {
        e.preventDefault();
        e.stopPropagation();
        const code = this._buffer.trim();
        this._clearBuffer();
        if (code) this._emit(code, "hid");
      } else {
        this._clearBuffer();
      }
      return;
    }

    if (e.ctrlKey) return;

    if (e.key.length === 1) {
      if (this._buffer.length === 0 || delta <= 120) {
        this._buffer += e.key;
        this._lastTime = now;
        clearTimeout(this._resetTimer);
        this._resetTimer = setTimeout(() => this._clearBuffer(), 220);
      } else {
        // Pulsación humana lenta: reiniciar buffer con la nueva tecla
        this._buffer = e.key;
        this._lastTime = now;
        clearTimeout(this._resetTimer);
        this._resetTimer = setTimeout(() => this._clearBuffer(), 220);
      }
    }
  }

  _clearBuffer() {
    this._buffer = "";
    this._lastTime = 0;
    clearTimeout(this._resetTimer);
  }

  _isEditable(el) {
    if (!el) return false;
    const tag = (el.tagName || "").toUpperCase();
    return tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || el.isContentEditable;
  }

  _emit(code, source) {
    if (typeof this.onScan === "function") {
      this.onScan(code, source);
    }
  }

  beep(type = "ok") {
    if (!this.soundEnabled) return;
    try {
      const AudioCtx = window.AudioContext || window.webkitAudioContext;
      if (!AudioCtx) return;
      if (!this._audioCtx) {
        this._audioCtx = new AudioCtx();
      }
      if (this._audioCtx.state === "suspended") {
        this._audioCtx.resume();
      }

      const now = this._audioCtx.currentTime;
      if (type === "ok") {
        this._tone(1320, now, 0.08, 0.14);
      } else if (type === "sale") {
        this._tone(988, now, 0.07, 0.14);
        this._tone(1318, now + 0.08, 0.12, 0.16);
      } else if (type === "warn") {
        this._tone(440, now, 0.11, 0.14);
        this._tone(340, now + 0.13, 0.14, 0.14);
      } else {
        this._tone(240, now, 0.18, 0.16);
      }
    } catch {
      // Navegador bloqueó audio antes de interacción
    }
  }

  _tone(freq, startTime, duration, gainVal) {
    const osc = this._audioCtx.createOscillator();
    const gain = this._audioCtx.createGain();
    osc.type = "sine";
    osc.frequency.setValueAtTime(freq, startTime);
    gain.gain.setValueAtTime(gainVal, startTime);
    gain.gain.exponentialRampToValueAtTime(0.001, startTime + duration);
    osc.connect(gain);
    gain.connect(this._audioCtx.destination);
    osc.start(startTime);
    osc.stop(startTime + duration);
  }
}

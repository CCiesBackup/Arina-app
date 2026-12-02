import {
  AfterViewInit, Component, DestroyRef, ElementRef, OnInit, ViewChild, computed, inject, signal,
} from '@angular/core';
import { FormControl, FormRecord, ReactiveFormsModule, ValidatorFn } from '@angular/forms';
import { NgTemplateOutlet } from '@angular/common';
import { debounceTime } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { api, ApiError, message } from '../../shared/api';
import { Brand } from '../../shared/brand';

type Value = string | number | string[] | null;
export interface Question {
  id: string;
  label: string;
  type: 'TEXT' | 'MULTILINE' | 'NUMBER' | 'SINGLE_CHOICE' | 'MULTIPLE_CHOICE' | 'DROPDOWN';
  required: boolean;
  min: number | null;
  max: number | null;
  maxLength: number | null;
  options: string[];
}
interface SlideBlock {
  kind: 'LEAD' | 'TEXT' | 'BULLETS' | 'STEPS' | 'NOTE';
  heading: string | null;
  text: string | null;
  items: string[];
}

interface Slide {
  blocks: SlideBlock[];
  example: string | null;
  illustrationStrip: boolean;
}

interface View {
  id: string;
  type: string;
  title: string;
  content: string[];
  questions: Question[];
  slide?: Slide | null;
  video: { url: string; mode: 'blob' | 'stream'; autoplay: boolean; seek: boolean } | null;
  illustration: { url: string; alt: string } | null;
}
interface State {
  status: string;
  revision: number;
  draftSequence: number;
  position: number;
  total: number;
  expiresAt: string;
  step: View;
  draft: Record<string, Value>;
  canBack: boolean;
}
interface Welcome { step: View; accessCodeRequired: boolean; total: number }
interface EventRecord { id: string; stepId: string; revision: number; type: string; clientAt: string }

const base = '/api/study';
const pendingKey = 'uhh-study-start';
const expiryKey = 'uhh-study-expiry';

export function validateValue(question: Question): ValidatorFn {
  return control => {
    const value: Value = control.value;
    const empty = value == null || (typeof value === 'string' && !value.trim()) || (Array.isArray(value) && !value.length);
    if (empty) return question.required ? { required: true } : null;
    if (question.type === 'NUMBER' && (typeof value !== 'number' || !Number.isInteger(value)
      || (question.min !== null && value < question.min) || (question.max !== null && value > question.max))) {
      return { range: true };
    }
    if (typeof value === 'string' && question.maxLength !== null && value.length > question.maxLength) return { length: true };
    return null;
  };
}

export function startKey(): string {
  return Array.from(crypto.getRandomValues(new Uint8Array(32)), byte => byte.toString(16).padStart(2, '0')).join('');
}

function readStorage(key: string) {
  try { return localStorage.getItem(key); } catch { return null; }
}
function writeStorage(key: string, value: string | null) {
  try { value === null ? localStorage.removeItem(key) : localStorage.setItem(key, value); } catch { /* Optional recovery metadata. */ }
}

@Component({
  selector: 'study-page',
  imports: [Brand, NgTemplateOutlet, ReactiveFormsModule],
  templateUrl: './study.html',
})
export class StudyPage implements OnInit, AfterViewInit {
  private readonly destroy = inject(DestroyRef);
  @ViewChild('heading') heading?: ElementRef<HTMLHeadingElement>;
  @ViewChild('stepBody') private stepBody?: ElementRef<HTMLElement>;
  @ViewChild('player') player?: ElementRef<HTMLVideoElement>;
  @ViewChild('consoleDialog') consoleDialog?: ElementRef<HTMLDialogElement>;

  readonly state = signal<State | null>(null);
  readonly welcome = signal<Welcome | null>(null);
  readonly view = computed(() => this.state()?.step ?? this.welcome()?.step);
  readonly pending = signal(false);
  readonly starting = signal(true);
  readonly online = signal(navigator.onLine);
  readonly error = signal('');
  readonly ended = signal(false);
  readonly needsRefresh = signal(false);
  readonly mediaError = signal('');
  readonly source = signal('');
  readonly buffering = signal(false);
  readonly percent = signal<number | null>(null);
  readonly playing = signal(false);
  readonly muted = signal(true);
  readonly pictureReady = signal(true);
  readonly code = new FormControl('', { nonNullable: true });
  readonly command = new FormControl('', { nonNullable: true });
  readonly commandError = signal('');
  readonly form = new FormRecord<FormControl<Value>>({});
  readonly ready = computed(() => !this.buffering() && !this.mediaError() && this.pictureReady());
  private draftSequence = 0;
  private requestKey = readStorage(pendingKey);
  private media?: AbortController;
  private objectUrl?: string;
  private mediaTimer?: ReturnType<typeof setTimeout>;
  private heartbeat?: ReturnType<typeof setInterval>;
  private eventQueue: EventRecord[] = [];
  private draining = false;

  ngOnInit() {
    this.form.valueChanges.pipe(debounceTime(500), takeUntilDestroyed(this.destroy)).subscribe(() => {
      if (this.form.dirty && !this.pending()) void this.autosave();
    });
    this.heartbeat = setInterval(() => {
      const state = this.state();
      if (state && !this.ended() && state.status !== 'COMPLETED') {
        void api(base + '/session/heartbeat', 'POST').catch(error => {
          if (state === this.state()) this.handleEnd(error);
        });
      }
      void this.sendEvents();
    }, 20_000);
    window.addEventListener('online', this.onlineAgain);
    window.addEventListener('offline', this.offline);
    window.addEventListener('pagehide', this.pageHidden);
    this.destroy.onDestroy(() => {
      clearInterval(this.heartbeat);
      this.release();
      window.removeEventListener('online', this.onlineAgain);
      window.removeEventListener('offline', this.offline);
      window.removeEventListener('pagehide', this.pageHidden);
    });
    void this.restore();
  }

  ngAfterViewInit() { if (this.view()) this.focus(); }

  async restore() {
    this.starting.set(true);
    this.error.set('');
    this.needsRefresh.set(false);
    try {
      let state: State | undefined;
      try {
        state = await api<State>(base + '/session');
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) {
          const recoveryExpiry = readStorage(expiryKey);
          if (recoveryExpiry && Date.parse(recoveryExpiry) <= Date.now()) {
            this.ended.set(true);
            this.error.set('Ihre Sitzung ist abgelaufen. Bitte wenden Sie sich an die Studienleitung.');
            return;
          }
          if (recoveryExpiry) {
            this.ended.set(true);
            this.error.set('Ihre Sitzung konnte nicht wiederhergestellt werden. Bitte wenden Sie sich an die Studienleitung.');
            return;
          }
          if (this.requestKey) {
            try {
              state = await api<State>(base + '/sessions', 'POST', { startKey: this.requestKey, accessCode: '' });
            } catch (resumeError) {
              if (!(resumeError instanceof ApiError) || resumeError.status !== 403) throw resumeError;
            }
          }
        } else throw error;
      }
      if (state) {
        this.accept(state);
        this.event('PAGE_RELOADED');
        this.event('SESSION_RESUMED');
      } else {
        this.welcome.set(await api<Welcome>(base + '/welcome'));
        this.focus();
      }
    } catch (error) {
      this.handleEnd(error);
      if (!this.ended()) this.error.set(message(error));
    } finally { this.starting.set(false); }
  }

  async next() {
    if (this.pending() || !this.ready() || this.ended()) return;
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      this.error.set('Bitte prüfen Sie die markierten Pflichtfelder.');
      this.stepBody?.nativeElement.querySelector<HTMLElement>(
        'input.ng-invalid, select.ng-invalid, textarea.ng-invalid',
      )?.focus();
      return;
    }
    if (!this.state() && this.welcome()?.accessCodeRequired && !this.code.value.trim()) {
      this.error.set('Bitte geben Sie den Zugangscode ein.');
      return;
    }
    this.error.set('');
    this.pending.set(true);
    try {
      if (this.state()) {
        const state = await api<State>(base + '/session/advance', 'POST', this.change());
        this.accept(state);
      } else {
        this.accept(await this.start());
      }
    } catch (error) {
      this.handleEnd(error);
      if (!this.ended()) this.error.set(message(error));
      if (error instanceof ApiError && error.status === 409) this.needsRefresh.set(true);
    } finally { this.pending.set(false); }
  }

  async back() {
    if (!this.state()?.canBack || this.pending() || !this.online() || this.ended()) return;
    this.error.set('');
    this.pending.set(true);
    try {
      this.accept(await api<State>(base + '/session/back', 'POST', this.change()));
    } catch (error) {
      this.handleEnd(error);
      if (!this.ended()) this.error.set(message(error));
      if (error instanceof ApiError && error.status === 409) this.needsRefresh.set(true);
    } finally { this.pending.set(false); }
  }

  openConsole() {
    this.command.reset();
    this.commandError.set('');
    this.consoleDialog?.nativeElement.showModal();
  }

  closeConsole() {
    this.consoleDialog?.nativeElement.close();
  }

  async submitCommand(event: Event) {
    event.preventDefault();
    if (this.starting() || this.pending() || !this.online()) return;
    this.commandError.set('');
    const command = this.command.value.trim().toLowerCase();
    const jump = /^jump\s+([1-9]\d*)$/.exec(command);
    const position = jump ? Number(jump[1]) : 0;
    if (command !== 'reset' && (!Number.isSafeInteger(position) || position < 1)) {
      this.commandError.set('Unbekannter Befehl.');
      return;
    }
    const state = this.state();
    this.pending.set(true);
    try {
      if (command === 'reset' || position === 1) {
        this.returnToWelcome(await api<Welcome>(base + '/session/reset', 'POST'));
      } else {
        const next = state
          ? await api<State>(base + '/session/jump', 'POST', { revision: state.revision, position })
          : await this.start(position);
        this.accept(next);
      }
      this.closeConsole();
    } catch (error) {
      if (!state && error instanceof ApiError && error.status >= 400 && error.status < 500) {
        this.requestKey = null;
        writeStorage(pendingKey, null);
      }
      this.commandError.set(message(error));
    } finally { this.pending.set(false); }
  }

  private start(jumpTo?: number) {
    this.requestKey ??= startKey();
    writeStorage(pendingKey, this.requestKey);
    return api<State>(base + '/sessions', 'POST', { startKey: this.requestKey, accessCode: this.code.value, jumpTo });
  }

  private returnToWelcome(welcome: Welcome) {
    this.eventQueue = [];
    this.release();
    this.state.set(null);
    this.welcome.set(welcome);
    this.ended.set(false);
    this.error.set('');
    this.needsRefresh.set(false);
    this.pictureReady.set(true);
    this.mediaError.set('');
    this.buffering.set(false);
    this.code.reset();
    this.requestKey = null;
    writeStorage(pendingKey, null);
    writeStorage(expiryKey, null);
    for (const id of Object.keys(this.form.controls)) this.form.removeControl(id, { emitEvent: false });
    this.form.markAsPristine();
    this.form.markAsUntouched();
    this.focus();
  }

  private accept(state: State) {
    this.ended.set(false);
    this.error.set('');
    this.needsRefresh.set(false);
    this.release();
    this.state.set(state);
    writeStorage(expiryKey, state.expiresAt);
    writeStorage(pendingKey, null);
    this.requestKey = null;
    this.draftSequence = state.draftSequence;
    Object.keys(this.form.controls).forEach(id => this.form.removeControl(id, { emitEvent: false }));
    state.step.questions.forEach(q => this.form.addControl(q.id, new FormControl<Value>(state.draft[q.id] ?? null, validateValue(q)),
      { emitEvent: false }));
    this.form.markAsPristine();
    this.form.markAsUntouched();
    this.pictureReady.set(!state.step.illustration);
    this.mediaError.set('');
    if (state.step.video) void this.loadVideo();
    else {
      this.buffering.set(false);
      if (!state.step.illustration) this.event('STEP_DISPLAYED');
    }
    this.focus();
  }

  private change() {
    const state = this.state()!;
    return { stepId: state.step.id, revision: state.revision, draftSequence: ++this.draftSequence, answers: this.form.getRawValue() };
  }

  private async autosave() {
    if (!this.state() || !this.view()?.questions.length || !navigator.onLine || this.ended()) return;
    try {
      await api(base + '/session/draft-answers', 'PUT', this.change());
    } catch (error) {
      this.handleEnd(error);
      if (!(error instanceof ApiError) || error.status >= 500) {
        this.error.set('Die Zwischenspeicherung war nicht möglich. Ihre Eingaben bleiben auf dieser Seite erhalten.');
      }
    }
  }

  async loadVideo() {
    const video = this.view()?.video;
    if (!video) return;
    this.release();
    this.buffering.set(true);
    this.mediaError.set('');
    this.percent.set(null);
    const controller = new AbortController();
    this.media = controller;
    this.mediaTimer = setTimeout(() => this.videoError(), 50_000);
    this.event('VIDEO_LOADING');
    try {
      if (video.mode === 'stream') {
        this.source.set(video.url);
        return;
      }
      const result = await fetch(video.url, { signal: controller.signal, credentials: 'same-origin', cache: 'no-store' });
      if (!result.ok || !result.body) throw new Error('Video unavailable');
      const length = Number(result.headers.get('Content-Length'));
      const parts: Uint8Array<ArrayBuffer>[] = [];
      const reader = result.body.getReader();
      let received = 0;
      for (;;) {
        const chunk = await reader.read();
        if (chunk.done) break;
        parts.push(new Uint8Array(chunk.value));
        received += chunk.value.byteLength;
        if (length > 0) this.percent.set(Math.min(100, Math.round(received * 100 / length)));
      }
      if (controller.signal.aborted) return;
      this.objectUrl = URL.createObjectURL(new Blob(parts, { type: 'video/mp4' }));
      this.source.set(this.objectUrl);
    } catch {
      if (!controller.signal.aborted) this.videoError();
    }
  }

  videoReady() {
    if (!this.buffering()) return;
    clearTimeout(this.mediaTimer);
    this.buffering.set(false);
    this.event('VIDEO_LOADED');
    if (this.pictureReady()) this.event('STEP_DISPLAYED');
  }

  imageReady() {
    if (this.pictureReady()) return;
    this.pictureReady.set(true);
    if (!this.buffering()) this.event('STEP_DISPLAYED');
  }

  imageError() {
    this.mediaError.set('Die Abbildung konnte nicht geladen werden.');
  }

  retryMedia() {
    const state = this.state();
    if (state && !this.pictureReady()) this.accept(state);
    else void this.loadVideo();
  }

  videoError() {
    clearTimeout(this.mediaTimer);
    this.media?.abort();
    this.buffering.set(false);
    this.mediaError.set('Das Video konnte nicht geladen werden.');
    this.event('VIDEO_FAILED');
  }

  playback(type: string) {
    if (!this.source()) return;
    this.playing.set(type === 'VIDEO_PLAYING');
    this.event(type);
  }

  replay() {
    const player = this.player?.nativeElement;
    if (!player) return;
    player.currentTime = 0;
    this.event('VIDEO_REPLAYED');
    void player.play().catch(() => undefined);
  }

  togglePlayback() {
    const player = this.player?.nativeElement;
    if (!player) return;
    if (player.paused) void player.play().catch(() => undefined);
    else player.pause();
  }

  toggleSound() {
    const player = this.player?.nativeElement;
    if (player) { player.muted = !player.muted; this.muted.set(player.muted); }
  }

  pick(question: Question, option: string, selected: boolean) {
    const control = this.form.controls[question.id];
    const chosen = Array.isArray(control.value) ? control.value : [];
    control.markAsDirty();
    control.setValue(selected ? [...chosen, option] : chosen.filter(item => item !== option));
    this.form.markAsDirty();
  }

  checked(question: Question, option: string) {
    const value = this.form.controls[question.id]?.value;
    return Array.isArray(value) && value.includes(option);
  }

  private release() {
    clearTimeout(this.mediaTimer);
    this.media?.abort();
    const player = this.player?.nativeElement;
    if (player) { player.pause(); player.removeAttribute('src'); player.load(); }
    if (this.objectUrl) URL.revokeObjectURL(this.objectUrl);
    this.objectUrl = undefined;
    this.source.set('');
    this.playing.set(false);
    this.muted.set(true);
  }

  private handleEnd(error: unknown) {
    if (error instanceof ApiError && error.status === 410) {
      this.release();
      this.ended.set(true);
      this.error.set(error.message);
    }
  }

  private focus() {
    setTimeout(() => {
      if (this.stepBody) this.stepBody.nativeElement.scrollTop = 0;
      this.heading?.nativeElement.focus({preventScroll: true});
    }, 0);
  }

  event(type: string) {
    const state = this.state();
    if (!state || this.eventQueue.length >= 100) return;
    this.eventQueue.push({ id: crypto.randomUUID(), stepId: state.step.id, revision: state.revision, type,
      clientAt: new Date().toISOString() });
    void this.sendEvents();
  }

  private async sendEvents() {
    if (this.draining || !navigator.onLine || this.ended()) return;
    this.draining = true;
    try {
      while (this.eventQueue.length) {
        const event = this.eventQueue[0];
        try {
          await api(base + '/session/events', 'POST', event);
          if (this.eventQueue[0] === event) this.eventQueue.shift();
        } catch (error) {
          if (this.eventQueue[0] !== event) continue;
          if (error instanceof ApiError && [400, 404].includes(error.status)) this.eventQueue.shift();
          else { this.handleEnd(error); break; }
        }
      }
    } finally { this.draining = false; }
  }

  private readonly onlineAgain = () => {
    this.online.set(true);
    this.event('CONNECTION_RESTORED');
    if (this.form.dirty && !this.pending()) void this.autosave();
  };
  private readonly offline = () => { this.online.set(false); this.event('CONNECTION_INTERRUPTED'); };
  private readonly pageHidden = () => {
    if (!this.state() || !this.form.dirty || this.pending() || this.ended()) return;
    void fetch(base + '/session/draft-answers', {
      method: 'PUT', headers: { 'X-Study-Request': '1', 'Content-Type': 'application/json' },
      body: JSON.stringify(this.change()), keepalive: true, credentials: 'same-origin',
    }).catch(() => undefined);
  };
}

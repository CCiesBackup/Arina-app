import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink, RouterLinkActive } from '@angular/router';
import { api, ApiError, message } from '../../shared/api';

type Status = 'UNINITIALIZED' | 'IN_PROGRESS' | 'COMPLETED' | 'ABANDONED' | 'EXPIRED';
type GroupId = 1 | 2;
export interface Summary {
  id: string; number: number; participantId: string | null; status: Status; groupId: GroupId | null;
  realMode: boolean; workflowVersion: string; questionnaireVersion: string; stepId: string; stepTitle: string; section: string;
  gesture: number | null; position: number; total: number; progress: number; createdAt: string; lastActivity: string;
  completedAt: string | null; expiresAt: string; connected: boolean; answers: number; videoState: string | null;
  recentErrors: StudyEvent[];
}
interface StudyEvent { id: string; stepId: string; type: string; clientAt: string | null; receivedAt: string; revision: number }
interface Response { stepId: string; questionId: string; question: string; answer: string; submittedAt: string }
interface Gesture { number: number; meaning: string | null; answer: string | null; submittedAt: string | null }
interface Detail { session: Summary; questionnaire: Response[]; examples: Response[]; gestures: Gesture[]; events: StudyEvent[] }
interface Invitation { participantId: string; groupId: GroupId; code: string; expiresAt: string }
interface Settings {
  realMode: boolean; workflowVersion: string; questionnaireVersion: string;
  backend: boolean; database: boolean; reportZone: string; latestBackup: string | null;
}
interface Readiness {
  expected: number; available: number; missing: string[]; errors: string[]; placeholders: boolean; questionnaireFinalized: boolean;
  ready: boolean; videos: { slot: string; size: number; available: boolean; placeholder: boolean }[];
}
export const statuses: Record<Status, string> = {
  UNINITIALIZED: 'Wartet auf Aktivierung', IN_PROGRESS: 'Läuft', COMPLETED: 'Abgeschlossen',
  ABANDONED: 'Abgebrochen', EXPIRED: 'Abgelaufen',
};
const sections: Record<string, string> = {
  WELCOME: 'Start', ACCESS_CODE: 'Teilnahme-Code', INFORMATION: 'Information', PARTICIPANT_IDENTIFICATION: 'Teilnahme', QUESTIONNAIRE: 'Fragebogen',
  EXPLANATION: 'Einführung', EXAMPLE_VIDEO: 'Übung', EXAMPLE_QUESTION: 'Übung',
  STUDY_VIDEO: 'Hauptteil', STUDY_QUESTION: 'Hauptteil', COMPLETION: 'Abschluss',
};
const eventLabels: Record<string, string> = {
  SESSION_CREATED: 'Sitzung erstellt', ACCESS_ACCEPTED: 'Teilnahme-Code bestätigt', SESSION_ACTIVATED: 'Sitzung aktiviert',
  IDENTIFICATION_SUBMITTED: 'Teilnahme bestätigt', STEP_ENTERED: 'Schritt begonnen',
  STEP_DISPLAYED: 'Schritt angezeigt', ANSWER_UPDATED: 'Zwischenstand gespeichert', ANSWER_SUBMITTED: 'Antwort gespeichert',
  STEP_COMPLETED: 'Schritt abgeschlossen', VIDEO_LOADING: 'Video wird geladen', VIDEO_LOADED: 'Video bereit',
  VIDEO_FAILED: 'Video konnte nicht geladen werden', VIDEO_PLAYING: 'Video läuft', VIDEO_PAUSED: 'Video pausiert',
  VIDEO_ENDED: 'Video beendet', VIDEO_REPLAYED: 'Video neu gestartet', PAGE_RELOADED: 'Seite neu geladen',
  SESSION_RESUMED: 'Sitzung wiederhergestellt', CONNECTION_INTERRUPTED: 'Verbindung unterbrochen',
  CONNECTION_RESTORED: 'Verbindung wiederhergestellt', SESSION_COMPLETED: 'Sitzung abgeschlossen',
  SESSION_ABANDONED: 'Sitzung abgebrochen', STEP_REOPENED: 'Vorheriger Schritt geöffnet',
  STEP_CORRECTED: 'Vorheriger Schritt erneut gespeichert', CONSOLE_JUMP: 'Schritt per Konsole gewählt',
  CONSOLE_RESET: 'Sitzung per Konsole zurückgesetzt', REHEARSAL_JUMP: 'Schritt im Probebetrieb gewählt',
  REHEARSAL_RESET: 'Probebetrieb zurückgesetzt',
};
function localDay(value: string) {
  const d = new Date(value);
  return [d.getFullYear(), d.getMonth() + 1, d.getDate()].map(x => String(x).padStart(2, '0')).join('-');
}
export function sessionLabel(session: Summary) { return session.participantId ?? `Sitzung ${session.number}`; }

export function filterSessions(sessions: Summary[], query: string, status: string, group: string, from: string, through: string,
                               sort: string) {
  const search = query.trim().toLocaleLowerCase('de');
  return sessions.filter(s => {
    const day = localDay(s.createdAt);
    return (!search || sessionLabel(s).toLocaleLowerCase('de').includes(search))
      && (!status || status === s.status) && (!group || group === String(s.groupId))
      && (!from || day >= from) && (!through || day <= through);
  }).sort((a, b) => {
    switch (sort) {
      case 'oldest': return a.number - b.number;
      case 'participant': return sessionLabel(a).localeCompare(sessionLabel(b), 'de', {numeric: true});
      case 'progress': return b.progress - a.progress;
      case 'answers': return b.answers - a.answers;
      case 'completed': return (b.completedAt ?? '').localeCompare(a.completedAt ?? '');
      default: return b.number - a.number;
    }
  });
}

export function overviewSession(sessions: Summary[]): Summary | undefined {
  let latest: Summary | undefined;
  let latestActivity = -Infinity;
  for (const session of sessions) {
    const completed = session.status === 'COMPLETED';
    const active = session.status === 'IN_PROGRESS' || (session.status === 'UNINITIALIZED' && session.connected);
    if (!completed && !active) continue;
    const activity = Date.parse(completed ? session.completedAt ?? session.lastActivity : session.lastActivity);
    if (activity > latestActivity || (activity === latestActivity && completed && latest?.status !== 'COMPLETED')) {
      latest = session;
      latestActivity = activity;
    }
  }
  return latest;
}

@Component({selector: 'research-console', imports: [ReactiveFormsModule, RouterLink, RouterLinkActive], templateUrl: './console.html'})
export class ConsolePage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  readonly tab = this.route.snapshot.data['tab'] as 'overview' | 'sessions' | 'settings' | 'detail';
  readonly statuses = statuses;
  readonly statusKeys = Object.keys(statuses) as Status[];
  readonly sections = sections;
  readonly eventLabels = eventLabels;
  readonly sessionLabel = sessionLabel;
  readonly sessionId = this.route.snapshot.paramMap.get('id');
  readonly settings = signal<Settings | null>(null);
  readonly readiness = signal<Readiness | null>(null);
  readonly detail = signal<Detail | null>(null);
  readonly sessions = signal<Summary[]>([]);
  readonly loading = signal(true);
  readonly authorized = signal(false);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly connection = signal<'live' | 'poll' | 'connecting'>('connecting');
  readonly filters = new FormGroup({
    query: new FormControl('', {nonNullable: true}), status: new FormControl('', {nonNullable: true}),
    group: new FormControl('', {nonNullable: true}), from: new FormControl('', {nonNullable: true}),
    through: new FormControl('', {nonNullable: true}), sort: new FormControl('start', {nonNullable: true}),
  });
  readonly participantId = new FormControl('', {nonNullable: true, validators: [
    Validators.required, Validators.pattern(/^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/),
  ]});
  readonly invitationGroup = new FormControl<GroupId | null>(null, Validators.required);
  readonly invitation = signal<Invitation | null>(null);
  readonly invitationFeedback = signal('');
  readonly excel = new FormControl(false, {nonNullable: true});
  readonly login = new FormGroup({
    password: new FormControl('', {nonNullable: true, validators: [Validators.required]}),
  });
  readonly confirmation = new FormControl('', {nonNullable: true});
  readonly active = computed(() => this.sessions().filter(s => ['UNINITIALIZED', 'IN_PROGRESS'].includes(s.status)));
  readonly featuredSession = computed(() => overviewSession(this.sessions()));
  private stream?: EventSource;
  private poll?: ReturnType<typeof setInterval>;
  private refreshPending = false;
  private destroyed = false;

  ngOnInit() {
    this.destroy.onDestroy(() => { this.destroyed = true; this.closeLive(); });
    void this.open();
  }
  private async open() {
    this.loading.set(true);
    this.error.set('');
    try {
      await this.refresh(true);
      this.authorized.set(true);
      if (this.tab === 'settings' || this.tab === 'overview') await this.getConfig();
      if (!this.destroyed) this.connect();
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 401)) this.handle(error);
    } finally { this.loading.set(false); }
  }
  async signIn() {
    if (this.busy() || this.login.invalid) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await api('/api/admin/login', 'POST', this.login.getRawValue());
      this.login.reset();
      await this.open();
    } catch (error) { this.error.set(message(error)); }
    finally { this.busy.set(false); }
  }
  async signOut() {
    try {
      await api('/api/admin/logout', 'POST');
      this.closeLive();
      this.authorized.set(false);
      this.sessions.set([]);
      this.detail.set(null);
      this.settings.set(null);
      this.invitation.set(null);
      this.invitationFeedback.set('');
      this.participantId.reset();
      this.invitationGroup.reset();
    } catch (error) { this.handle(error); }
  }

  async issueInvitation() {
    const groupId = this.invitationGroup.value;
    if (this.busy() || this.participantId.invalid || groupId === null) return;
    this.busy.set(true);
    this.invitationFeedback.set('');
    this.error.set('');
    try {
      this.invitation.set(await api<Invitation>('/api/admin/invitations', 'POST', {participantId: this.participantId.value, groupId}));
      this.invitationGroup.reset();
    } catch (error) { this.handle(error); }
    finally { this.busy.set(false); }
  }

  async copyInvitation(input: HTMLInputElement) {
    try {
      await navigator.clipboard.writeText(input.value);
      this.invitationFeedback.set('Code wurde kopiert.');
    } catch {
      input.focus();
      input.select();
      this.invitationFeedback.set('Der Code ist markiert und kann manuell kopiert werden.');
    }
  }
  private connect() {
    this.closeLive();
    this.connection.set('connecting');
    this.stream = new EventSource('/api/admin/live');
    this.stream.onopen = () => this.connection.set('live');
    this.stream.onerror = () => this.connection.set('poll');
    this.stream.addEventListener('update', () => void this.refresh());
    this.stream.addEventListener('heartbeat', () => void this.refresh());
    this.poll = setInterval(() => {
      if (this.connection() !== 'live') void this.refresh();
    }, 5000);
  }
  private closeLive() {
    this.stream?.close();
    clearInterval(this.poll);
  }
  private async refresh(rethrow = false) {
    if (this.refreshPending || this.destroyed) return;
    this.refreshPending = true;
    try {
      if (this.sessionId) this.detail.set(await api<Detail>('/api/admin/sessions/' + this.sessionId));
      else this.sessions.set(await api<Summary[]>('/api/admin/sessions'));
    } catch (error) {
      if (rethrow) throw error;
      this.handle(error);
    } finally { this.refreshPending = false; }
  }
  private async getConfig() {
    try { this.settings.set(await api<Settings>('/api/admin/settings')); }
    catch (error) { this.handle(error); }
    await this.getReadiness();
  }
  async getReadiness(validate = false) {
    try {
      this.readiness.set(await api<Readiness>(validate ? '/api/admin/videos/validate?real=true' : '/api/admin/readiness',
        validate ? 'POST' : 'GET'));
    } catch (error) { this.handle(error); }
  }
  async validate() {
    if (this.busy()) return;
    this.error.set('');
    this.busy.set(true);
    try { await this.getReadiness(true); }
    finally { this.busy.set(false); }
  }
  async changeSettings(change: { realMode: boolean; confirmed: boolean }) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      this.settings.set(await api<Settings>('/api/admin/settings', 'PATCH', change));
      if (change.realMode !== undefined) await this.getReadiness();
    } catch (error) { this.handle(error); await this.getConfig(); }
    finally { this.busy.set(false); }
  }
  async setMode() {
    const realMode = !this.settings()?.realMode;
    if (window.confirm(realMode ? 'In den Studienmodus wechseln?' : 'In den Entwicklungsmodus wechseln?')) {
      await this.changeSettings({realMode, confirmed: true});
    }
  }
  async endSession(remove: boolean) {
    const id = this.sessionId;
    if (!id || this.busy()) return;
    this.error.set('');
    this.busy.set(true);
    try {
      await api('/api/admin/sessions/' + id + (remove ? '' : '/abandon'), remove ? 'DELETE' : 'POST',
        {confirmation: this.confirmation.value});
      this.confirmation.reset();
      if (remove) await this.router.navigate(['/sitzungen']);
      else await this.refresh();
    } catch (error) { this.handle(error); }
    finally { this.busy.set(false); }
  }
  async download(path: string) {
    this.error.set('');
    try {
      const response = await fetch('/api/admin/' + path + '?excel=' + this.excel.value,
        {credentials: 'same-origin', cache: 'no-store'});
      if (!response.ok) {
        if (response.status === 401) throw new ApiError(401, 'Bitte melden Sie sich erneut an.');
        const payload = await response.json().catch(() => ({})) as {message?: string};
        throw new ApiError(response.status, payload.message || 'Die Datei konnte nicht heruntergeladen werden.');
      }
      const filename = response.headers.get('Content-Disposition')?.match(/filename\*=UTF-8''([^;]+)/i)?.[1];
      const url = URL.createObjectURL(await response.blob());
      const a = document.createElement('a');
      a.href = url;
      a.download = filename ? decodeURIComponent(filename) : path.split('/').pop()!;
      a.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (error) { this.handle(error); }
  }
  table() {
    const f = this.filters.getRawValue();
    return filterSessions(this.sessions(), f.query, f.status, f.group, f.from, f.through, f.sort);
  }
  date(value: string | null) {
    return value ? new Intl.DateTimeFormat('de-DE', {dateStyle: 'medium', timeStyle: 'short'}).format(new Date(value)) : '—';
  }
  groupLabel(groupId: GroupId | null) { return groupId == null ? '—' : `Gruppe ${groupId}`; }
  countStatus(value: Status) { return this.sessions().filter(s => s.status === value).length; }
  countGroup(groupId: GroupId) { return this.sessions().filter(s => s.groupId === groupId).length; }
  private handle(error: unknown) {
    if (error instanceof ApiError && error.status === 401) {
      this.authorized.set(false);
      this.closeLive();
      this.sessions.set([]);
      this.detail.set(null);
      this.invitation.set(null);
    }
    this.error.set(message(error));
  }
}

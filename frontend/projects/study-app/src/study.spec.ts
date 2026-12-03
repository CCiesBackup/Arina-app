import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { StudyPage, type Question, validateValue } from './study';

const ageQuestion: Question = {id: 'age', label: 'Wie alt sind Sie?', type: 'SINGLE_CHOICE', required: true,
  min: null, max: null, maxLength: null, options: ['18 - 30 Jahre', '31 - 45 Jahre', '46 - 60 Jahre', 'über 60 Jahre']};

afterEach(() => {
  TestBed.resetTestingModule();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  localStorage.clear();
});

describe('Participant workflow', () => {
  it('validates required answers and integer bounds', () => {
    const numberQuestion: Question = {...ageQuestion, type: 'NUMBER', min: 18, max: 130, options: []};
    const control = new FormControl<number | null>(null, validateValue(numberQuestion));
    expect(control.errors).toEqual({required: true});
    control.setValue(18.5);
    expect(control.errors).toEqual({range: true});
    control.setValue(18);
    expect(control.valid).toBe(true);
  });

  it('renders the recovered step and its saved draft', async () => {
    const state = {revision: 4, draftSequence: 6, status: 'IN_PROGRESS', position: 6, total: 108, expiresAt: '2026-12-02T18:00:00Z',
      step: {id: 'demographics', type: 'QUESTIONNAIRE', title: 'Hintergrundfragebogen', content: [], questions: [ageQuestion],
        video: null, illustration: null}, draft: {age: '31 - 45 Jahre'}};
    vi.stubGlobal('fetch', vi.fn(async (path: string) => path.endsWith('/session')
      ? Response.json(state) : new Response(null, {status: 204})));
    const fixture = TestBed.createComponent(StudyPage);
    const restore = vi.spyOn(fixture.componentInstance, 'restore');
    fixture.detectChanges();
    await restore.mock.results[0].value;
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('h1').textContent).toBe('Hintergrundfragebogen');
    const checkedAge = fixture.nativeElement.querySelector('input[type="radio"]:checked');
    expect(checkedAge?.closest('label')?.textContent?.trim()).toBe('31 - 45 Jahre');
    expect(fixture.nativeElement.querySelector('progress').max).toBe(108);
  });

  it('clears the participation code when the session is reset', async () => {
    const welcome = {step: {id: 'welcome', type: 'WELCOME', title: 'Willkommen', questions: [], content: [],
      video: null, illustration: null}, total: 98};
    vi.stubGlobal('fetch', vi.fn(async (path: string) => path.endsWith('/session')
      ? new Response(null, {status: 404}) : Response.json(welcome)));
    const fixture = TestBed.createComponent(StudyPage);
    const page = fixture.componentInstance;
    await page.restore();
    page.code.setValue('012345');
    page.command.setValue('reset');

    await page.submitCommand(new Event('submit'));

    expect(page.code.value).toBe('');
    expect(page.state()).toBeNull();
    expect(page.view()?.id).toBe('welcome');
  });

  it('keeps entered answers after a failed submit and sends one pending request', async () => {
    const state = {revision: 4, draftSequence: 0, status: 'IN_PROGRESS', position: 6, total: 108, expiresAt: '2026-12-02T18:00:00Z',
      step: {id: 'demographics', type: 'QUESTIONNAIRE', title: 'Hintergrundfragebogen', content: [], questions: [ageQuestion],
        video: null, illustration: null}, draft: {}};
    const request = vi.fn(async (path: string) => {
      if (path.endsWith('/session')) return Response.json(state);
      if (path.endsWith('/advance')) throw new TypeError('Network interrupted');
      return new Response(null, {status: 204});
    });
    vi.stubGlobal('fetch', request);
    const fixture = TestBed.createComponent(StudyPage);
    await fixture.componentInstance.restore();
    fixture.componentInstance.form.controls['age'].setValue('31 - 45 Jahre');
    await Promise.all([fixture.componentInstance.next(), fixture.componentInstance.next()]);
    expect(request.mock.calls.filter(([url]) => url.endsWith('/advance'))).toHaveLength(1);
    expect(fixture.componentInstance.form.controls['age'].value).toBe('31 - 45 Jahre');
    expect(fixture.componentInstance.error()).toContain('Verbindung');
  });

  it('lets a slow download continue while bytes arrive and offers a retry after two minutes without progress', async () => {
    vi.useFakeTimers();
    const video = {url: '/api/study/media/test', mode: 'blob', autoplay: true, seek: true};
    const state = {revision: 4, draftSequence: 0, status: 'IN_PROGRESS', position: 11, total: 98, expiresAt: '2026-12-02T18:00:00Z',
      step: {id: 'study-1', type: 'STUDY_QUESTION', title: 'Gebärde 1', content: [], questions: [], video, illustration: null}, draft: {}};
    let completeRead!: (chunk: ReadableStreamReadResult<Uint8Array>) => void;
    const read = () => new Promise<ReadableStreamReadResult<Uint8Array>>(resolve => { completeRead = resolve; });
    vi.stubGlobal('fetch', vi.fn(async (path: string) => {
      if (path === video.url) return {ok: true, headers: new Headers({'Content-Length': '4'}), body: {getReader: () => ({read})}};
      if (path.endsWith('/session')) return Response.json(state);
      return new Response(null, {status: 204});
    }));
    const fixture = TestBed.createComponent(StudyPage);
    const page = fixture.componentInstance;
    await page.restore();

    for (let received = 1; received <= 3; received++) {
      await vi.advanceTimersByTimeAsync(60_000);
      completeRead({done: false, value: new Uint8Array([received])});
      await Promise.resolve();
      expect(page.percent()).toBe(received * 25);
      expect(page.buffering()).toBe(true);
      expect(page.mediaError()).toBe('');
    }

    await vi.advanceTimersByTimeAsync(119_999);
    expect(page.buffering()).toBe(true);
    await vi.advanceTimersByTimeAsync(1);
    expect(page.buffering()).toBe(false);
    expect(page.mediaError()).toBe('Das Video konnte nicht geladen werden.');
    completeRead({done: true, value: undefined});
    await Promise.resolve();
    expect(page.source()).toBe('');
  });
});

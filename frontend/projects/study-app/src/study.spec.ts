import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { StudyPage, type Question, validateValue } from './study';

const required: Question = {id: 'age', label: 'Alter', type: 'NUMBER', required: true,
  min: 18, max: 130, maxLength: null, options: []};

afterEach(() => {
  TestBed.resetTestingModule();
  vi.unstubAllGlobals();
  localStorage.clear();
});

describe('Participant workflow', () => {
  it('validates required answers and integer bounds', () => {
    const control = new FormControl<number | null>(null, validateValue(required));
    expect(control.errors).toEqual({required: true});
    control.setValue(18.5);
    expect(control.errors).toEqual({range: true});
    control.setValue(18);
    expect(control.valid).toBe(true);
  });

  it('renders the recovered step and its saved draft', async () => {
    const state = {revision: 4, draftSequence: 6, status: 'IN_PROGRESS', position: 6, total: 106, expiresAt: '2026-12-02T18:00:00Z',
      step: {id: 'demographics', type: 'QUESTIONNAIRE', title: 'Lass uns kennenlernen!', content: [], questions: [required],
        video: null, illustration: null}, draft: {age: 32}};
    vi.stubGlobal('fetch', vi.fn(async (path: string) => path.endsWith('/session')
      ? Response.json(state) : new Response(null, {status: 204})));
    const fixture = TestBed.createComponent(StudyPage);
    const restore = vi.spyOn(fixture.componentInstance, 'restore');
    fixture.detectChanges();
    await restore.mock.results[0].value;
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('h1').textContent).toContain('Lass uns kennenlernen');
    expect(fixture.nativeElement.querySelector('#age').value).toBe('32');
    expect(fixture.nativeElement.querySelector('progress').max).toBe(106);
  });

  it('clears the optional access code when the session is reset', async () => {
    const welcome = {step: {id: 'welcome', type: 'WELCOME', title: 'Willkommen', questions: [], content: [],
      video: null, illustration: null}, accessCodeRequired: true, total: 96};
    vi.stubGlobal('fetch', vi.fn(async (path: string) => path.endsWith('/session')
      ? new Response(null, {status: 404}) : Response.json(welcome)));
    const fixture = TestBed.createComponent(StudyPage);
    const page = fixture.componentInstance;
    await page.restore();
    page.code.setValue('test-only');
    page.command.setValue('reset');

    await page.submitCommand(new Event('submit'));

    expect(page.code.value).toBe('');
    expect(page.state()).toBeNull();
    expect(page.view()?.id).toBe('welcome');
  });

  it('keeps entered answers after a failed submit and sends one pending request', async () => {
    const state = {revision: 4, draftSequence: 0, status: 'IN_PROGRESS', position: 6, total: 106, expiresAt: '2026-12-02T18:00:00Z',
      step: {id: 'demographics', type: 'QUESTIONNAIRE', title: 'Fragebogen', content: [], questions: [required],
        video: null, illustration: null}, draft: {}};
    const request = vi.fn(async (path: string) => {
      if (path.endsWith('/session')) return Response.json(state);
      if (path.endsWith('/advance')) throw new TypeError('Network interrupted');
      return new Response(null, {status: 204});
    });
    vi.stubGlobal('fetch', request);
    const fixture = TestBed.createComponent(StudyPage);
    await fixture.componentInstance.restore();
    fixture.componentInstance.form.controls['age'].setValue(44);
    await Promise.all([fixture.componentInstance.next(), fixture.componentInstance.next()]);
    expect(request.mock.calls.filter(([url]) => url.endsWith('/advance'))).toHaveLength(1);
    expect(fixture.componentInstance.form.controls['age'].value).toBe(44);
    expect(fixture.componentInstance.error()).toContain('Verbindung');
  });
});

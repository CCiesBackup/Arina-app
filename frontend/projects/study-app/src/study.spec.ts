import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { StudyPage, type Question, validateValue } from './study';

const ageQuestion: Question = {id: 'age', label: 'Wie alt sind Sie?', type: 'SINGLE_CHOICE', required: true,
  min: null, max: null, maxLength: null, options: ['18 - 30 Jahre', '31 - 45 Jahre', '46 - 60 Jahre', 'über 60 Jahre']};

afterEach(() => {
  TestBed.resetTestingModule();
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

  it('clears the optional access code when the session is reset', async () => {
    const welcome = {step: {id: 'welcome', type: 'WELCOME', title: 'Willkommen', questions: [], content: [],
      video: null, illustration: null}, accessCodeRequired: true, total: 98};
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
});

import { expect, test, type APIRequestContext, type Page } from '@playwright/test';
import { randomBytes } from 'node:crypto';

const admin = process.env['E2E_ADMIN_URL'] || 'http://127.0.0.1:18081';
const credentials = {password: 'Oktopus!'};
const headers = {'X-Study-Request': '1'};
const next = (page: Page) => page.getByRole('button', {name: 'Weiter', exact: true});
const testPass = 'synthetische Eingabe';
const unique = () => randomBytes(32).toString('hex');
const trialCount = 87;
const groupOneTotal = 108;
const groupTwoTotal = 109;

async function login(request: APIRequestContext) {
  const response = await request.post(admin + '/api/admin/login', {headers, data: credentials});
  expect(response.ok()).toBeTruthy();
}

async function current(page: Page) {
  const response = await page.request.get('/api/study/session');
  expect(response.ok()).toBeTruthy();
  return await response.json() as {step: {id: string; type: string; video?: {url: string}}; revision: number;
    status: string; position: number; groupId: number | null; draft: Record<string, string>};
}

async function invite(researcher: APIRequestContext, participantId: string, groupId: 1 | 2 = 1) {
  const response = await researcher.post(admin + '/api/admin/invitations', {headers, data: {participantId, groupId}});
  expect(response.ok()).toBeTruthy();
  const invitation = await response.json();
  expect(invitation.groupId).toBe(groupId);
  return invitation.code as string;
}

async function acceptCode(page: Page, code: string) {
  await next(page).click();
  await page.getByLabel('Teilnahme-Code', {exact: true}).fill(code);
  await next(page).click();
  await expect(page.getByRole('heading', {name: 'Willkommen'})).toBeVisible();
}

async function proceed(page: Page) {
  const old = await current(page);
  const response = page.waitForResponse(r => r.url().endsWith('/session/advance') && r.request().method() === 'POST');
  await next(page).click();
  expect((await response).ok()).toBeTruthy();
  await expect.poll(async () => (await current(page)).revision).toBe(old.revision + 1);
}

async function questionnaire(page: Page) {
  await expect(page.getByRole('heading', {name: 'Hintergrundfragebogen'})).toBeVisible();
  const choose = (question: string, answer: string) => page.getByRole('group', {name: question})
    .getByRole('radio', {name: answer, exact: true}).check();
  await choose('Wie alt sind Sie?', '31 - 45 Jahre');
  await choose('Wie beschreiben Sie Ihr Geschlecht?', 'keine Angabe');
  await choose('Was ist Ihr höchster Bildungsabschluss?', 'Bachelor');
  await page.getByLabel('Was studieren Sie bzw. in welchem Bereich sind Sie tätig?').fill('Sprachwissenschaft');
  await page.getByLabel('Welche Sprache(n) haben Sie als Erstsprache(n) erworben?').fill('Deutsch');
  await page.getByLabel('Welche weitere(n) Sprache(n) sprechen oder verwenden Sie regelmäßig').fill('Englisch');
  await page.getByLabel('In welchem Land sind Sie geboren?').fill('Deutschland');
  await page.getByLabel('In welchem Land bzw. in welchen Ländern sind Sie überwiegend aufgewachsen?').fill('Deutschland');
  await choose('Ist mindestens ein Elternteil außerhalb Deutschlands geboren?', 'Nein');
  await choose('Haben Sie vor dieser Studie bereits eine Gebärdensprache gelernt oder verwendet?', 'Nein');
  await choose('Haben Sie regelmäßig Kontakt zu gebärdensprachlichen Personen?', 'Nein');
  await choose('Haben Sie schon einmal an einer ähnlichen Studie oder Aufgabe teilgenommen', 'Nein');
}

test('Creates and copies a code in the overview and activates on slide 3', async ({page, context}) => {
  const control = await context.newPage();
  try {
    await control.addInitScript(() => {
      Object.defineProperty(navigator, 'clipboard', {value: {
        writeText: async (value: string) => sessionStorage.setItem('test-copied-code', value),
      }});
    });
    await control.goto(admin);
    await control.getByLabel('Passwort').fill(credentials.password);
    await control.getByRole('button', {name: 'Anmelden'}).click();
    const idInput = control.getByLabel('Teilnehmer-ID', {exact: true});
    const createCode = control.getByRole('button', {name: 'Code erstellen'});
    await idInput.fill('ungültige ID');
    await expect(createCode).toBeDisabled();
    const participantId = `Copy_${unique().slice(0, 10)}`;
    await idInput.fill(participantId);
    await expect(createCode).toBeDisabled();
    await control.getByLabel('Gruppe', {exact: true}).selectOption({label: 'Gruppe 2'});
    await createCode.click();
    const display = control.getByLabel(`Teilnahme-Code für ${participantId}`);
    await expect(display).toHaveValue(/^\d{6}$/);
    await expect(createCode).toBeDisabled();
    await control.getByRole('button', {name: 'Code kopieren'}).click();
    await expect(control.getByRole('status')).toContainText('Code wurde kopiert.');
    const code = await control.evaluate(() => sessionStorage.getItem('test-copied-code')!);
    expect(code).toBe(await display.inputValue());

    await page.setViewportSize({width: 390, height: 844});
    await page.goto('/');
    await next(page).click();
    const input = page.getByLabel('Teilnahme-Code', {exact: true});
    await expect(input).toBeVisible({timeout: 45_000});
    expect(await current(page)).toMatchObject({status: 'UNINITIALIZED', position: 2, groupId: null});
    await input.fill('01X');
    await expect(input).toHaveValue('01');
    await expect(next(page)).toBeDisabled();
    await input.fill(`${code.slice(0, 3)} ${code.slice(3)}`);
    await expect(input).toHaveValue(code);
    await page.screenshot({path: 'test-results/study-code-mobile.png'});
    await next(page).click();
    await expect(page.getByRole('heading', {name: 'Willkommen'})).toBeVisible();
    expect(await current(page)).toMatchObject({status: 'UNINITIALIZED', position: 3, groupId: 2});
    await page.reload();
    await expect(page.getByRole('heading', {name: 'Willkommen'})).toBeVisible();
    await proceed(page);
    expect(await current(page)).toMatchObject({status: 'IN_PROGRESS', position: 4, groupId: 2});
    await control.getByRole('link', {name: 'Sitzungen', exact: true}).click();
    await control.getByRole('searchbox').fill(participantId);
    await control.getByRole('link', {name: participantId}).click();
    await expect(control.getByText('Gruppe 2', {exact: true})).toBeVisible();
  } finally { await control.close(); }
});

test('Shows the expired access page and lets the participant start again', async ({page}) => {
  await page.goto('/');
  await next(page).click();
  await page.getByLabel('Teilnahme-Code', {exact: true}).fill('012345');
  await page.route('**/api/study/session/access', route => route.fulfill({status: 410,
    json: {message: 'Ihr Teilnahme-Code ist abgelaufen. Bitte bitten Sie die Studienleitung um einen neuen Code.'}}), {times: 1});
  await next(page).click();
  await expect(page.getByRole('heading', {name: 'Zugang beendet'})).toBeVisible();
  await expect(page.getByRole('alert')).toContainText('Ihr Teilnahme-Code ist abgelaufen');
  await page.getByRole('button', {name: 'Neuen Code eingeben'}).click();
  await expect(page.getByRole('heading', {name: 'Wahrnehmung und Interpretation von Gebärden'})).toBeVisible();
  await next(page).click();
  await expect(page.getByLabel('Teilnahme-Code', {exact: true})).toHaveValue('');
});

for (const groupId of [1, 2] as const) {
  test('Completes all trials for Gruppe ' + groupId, async ({page, playwright}) => {
    const researcher = await playwright.request.newContext();
    try {
      await login(researcher);
      const participantId = `Walkthrough-${unique().slice(0, 10)}`;
      await page.goto('/');
      await expect(next(page)).toBeVisible();
      await expect(page.locator('.study-card')).toHaveCSS('background-color', 'rgb(255, 255, 255)');
      if (groupId === 1) await page.screenshot({path: 'test-results/study-desktop.png'});
      await acceptCode(page, await invite(researcher, participantId, groupId));
      expect((await current(page)).groupId).toBe(groupId);
      const introductions: string[] = [];
      let trials = 0;
      const total = groupId === 1 ? groupOneTotal : groupTwoTotal;
      for (let i = 0; i < total; i++) {
        const {step} = await current(page);
        expect(JSON.stringify(step)).not.toMatch(/gesture_meaning|development\.mp4|"meaning"|"assets"/i);
        if (step.type === 'COMPLETION') break;
        if (step.type === 'EXPLANATION') {
          introductions.push(step.id);
          if (step.id === 'group-2-intro-3') {
            await expect(page.getByRole('img', {name: /Fragebogen mit Stift/})).toBeVisible();
            await page.screenshot({path: 'test-results/group-2-introduction.png'});
            const desktop = page.viewportSize()!;
            await page.setViewportSize({width: 390, height: 844});
            await expect(page.getByRole('img', {name: /Fragebogen mit Stift/})).toBeInViewport();
            await page.screenshot({path: 'test-results/group-2-introduction-mobile.png'});
            await page.setViewportSize(desktop);
          }
        }
        if (step.type === 'QUESTIONNAIRE') await questionnaire(page);
        if (step.type.endsWith('_QUESTION')) {
          await page.getByLabel('Antwort:').fill(testPass);
          if (step.type === 'STUDY_QUESTION') expect(step.id).toBe(`study-${++trials}`);
        }
        if (step.video) await expect(page.locator('video')).toBeVisible();
        await proceed(page);
      }
      await expect(page.getByRole('heading', {name: 'Vielen Dank für Ihre Teilnahme!'})).toBeVisible();
      expect(introductions).toEqual(groupId === 1
        ? Array.from({length: 10}, (_, i) => `explanation-${i + 5}`)
        : Array.from({length: 11}, (_, i) => `group-2-intro-${i + 1}`));
      expect(trials).toBe(trialCount);
      const sessions = await (await researcher.get(admin + '/api/admin/sessions')).json();
      const session = sessions.find((row: {participantId: string}) => row.participantId === participantId);
      expect(session.status).toBe('COMPLETED');
      expect(session.groupId).toBe(groupId);
      const csv = await researcher.get(admin + '/api/admin/sessions/' + session.id + '/answers.csv');
      const [header, firstAnswer] = (await csv.text()).split('\r\n');
      expect(header).toBe('"participant_id","group_id","gesture_number","gesture_meaning","participant_answer"');
      expect(firstAnswer).toContain(`"${participantId}","${groupId}","1",`);
      expect(firstAnswer).toContain(`,"${testPass}"`);
      const questionnaireCsv = await researcher.get(admin + '/api/admin/sessions/' + session.id + '/participants.csv');
      const questionnaireExport = await questionnaireCsv.text();
      expect(questionnaireExport).toContain(`"${participantId}","${groupId}",`);
      expect(questionnaireExport).toContain('Sprachwissenschaft');
      expect(questionnaireExport).toContain('31 - 45 Jahre');
      const pdf = await researcher.get(admin + '/api/admin/sessions/' + session.id + '/report.pdf');
      expect((await pdf.body()).subarray(0, 4).toString()).toBe('%PDF');
      if (groupId === 1) await test.info().attach('sample-report', {body: await pdf.body(), contentType: 'application/pdf'});
    } finally { await researcher.dispose(); }
  });
}

test('Recovers on mobile after an interrupted response and keeps the assigned group', async ({page, playwright}) => {
  const researcher = await playwright.request.newContext();
  try {
    await login(researcher);
    await page.setViewportSize({width: 390, height: 844});
    await page.goto('/');
    await expect(next(page)).toBeVisible();
    await page.screenshot({path: 'test-results/study-mobile.png'});
    await acceptCode(page, await invite(researcher, `Mobile-${unique().slice(0, 10)}`));
    const before = await current(page);
    const fresh = await playwright.request.newContext({baseURL: test.info().project.use.baseURL});
    const newSession = await fresh.post('/api/study/sessions', {headers, data: {startKey: unique()}});
    expect((await newSession.json()).groupId).toBeNull();
    const otherCode = await invite(researcher, `MobileGroup2-${unique().slice(0, 10)}`, 2);
    const otherGroup = await fresh.post('/api/study/session/access', {headers, data: {code: otherCode, revision: 0}});
    expect(otherGroup.ok()).toBeTruthy();
    expect(await otherGroup.json()).toMatchObject({total: groupTwoTotal, groupId: 2});
    await fresh.dispose();

    await page.route('**/api/study/session/advance', async route => {
      const committed = await route.fetch();
      expect(committed.ok()).toBeTruthy();
      await route.abort('failed');
    }, {times: 1});
    await next(page).click();
    await expect(page.getByRole('alert')).toContainText('Verbindung');
    await next(page).click();
    await expect(page.getByRole('heading', {name: 'Aufwandsentschädigung'})).toBeVisible();
    expect((await current(page)).revision).toBe(before.revision + 1);
    await page.reload();
    await expect(page.getByRole('heading', {name: 'Aufwandsentschädigung'})).toBeVisible();
    await proceed(page);
    await expect(page.getByText('Anschließend bekommen Sie eine Einführung', {exact: false})).toBeVisible();
    await proceed(page);
    await page.locator('#field').fill('Sprachwissenschaft');
    await expect.poll(async () => (await current(page)).draft['field']).toBe('Sprachwissenschaft');
    await page.reload();
    await expect(page.locator('#field')).toHaveValue('Sprachwissenschaft');
    expect(await page.locator('body').evaluate(el => el.scrollWidth <= window.innerWidth)).toBeTruthy();
  } finally { await researcher.dispose(); }
});

test('Saves the two education follow-ups and removes one when the choice is corrected', async ({page, playwright}) => {
  const researcher = await playwright.request.newContext();
  try {
    await login(researcher);
    const participantId = `Education-${unique().slice(0, 10)}`;
    await page.goto('/');
    await acceptCode(page, await invite(researcher, participantId));
    for (let i = 0; i < 3; i++) await proceed(page);
    await questionnaire(page);

    const degree = page.getByRole('group', {name: /Was ist Ihr höchster Bildungsabschluss/});
    const education = page.getByRole('group', {name: /Was ist Ihr aktueller Bildungsstatus/});
    const degreeDetail = page.getByLabel(/Bitte geben Sie Ihren höchsten Bildungsabschluss an/);
    const educationDetail = page.getByLabel(/Bitte beschreiben Sie Ihren aktuellen Bildungsstatus/);
    await expect(degreeDetail).toHaveCount(0);
    await expect(educationDetail).toHaveCount(0);
    await degree.getByRole('radio', {name: 'Sonstiges'}).check();
    await expect(degreeDetail).toBeVisible();
    await expect(educationDetail).toHaveCount(0);
    await next(page).click();
    await expect(degreeDetail).toBeFocused();
    await degreeDetail.fill('Fachwirtin');
    await education.getByRole('radio', {name: 'Sonstiges'}).check();
    await educationDetail.fill('Berufsbegleitende Weiterbildung');
    await expect.poll(async () => (await current(page)).draft).toMatchObject({
      'highest-degree-other': 'Fachwirtin', 'education-other': 'Berufsbegleitende Weiterbildung',
    });
    await page.reload();
    await expect(degreeDetail).toHaveValue('Fachwirtin');
    await expect(educationDetail).toHaveValue('Berufsbegleitende Weiterbildung');
    await proceed(page);

    const sessions = await (await researcher.get(admin + '/api/admin/sessions')).json();
    const session = sessions.find((row: {participantId: string}) => row.participantId === participantId);
    const url = `${admin}/api/admin/sessions/${session.id}`;
    const detail = await (await researcher.get(url)).json();
    expect(detail.questionnaire).toEqual(expect.arrayContaining([
      expect.objectContaining({questionId: 'highest-degree', answer: 'Sonstiges'}),
      expect.objectContaining({questionId: 'highest-degree-other', answer: 'Fachwirtin'}),
      expect.objectContaining({questionId: 'education', answer: 'Sonstiges'}),
      expect.objectContaining({questionId: 'education-other', answer: 'Berufsbegleitende Weiterbildung'}),
    ]));

    await page.getByRole('button', {name: 'Zurück'}).click();
    await expect(educationDetail).toHaveValue('Berufsbegleitende Weiterbildung');
    await education.getByRole('radio', {name: 'Bachelor'}).check();
    await expect(educationDetail).toHaveCount(0);
    await proceed(page);
    const csv = await (await researcher.get(url + '/participants.csv')).text();
    expect(csv).toContain('"highest-degree-other"');
    expect(csv).toContain('"Fachwirtin"');
    expect(csv).not.toContain('"education-other"');
    expect(csv).not.toContain('Berufsbegleitende Weiterbildung');
  } finally { await researcher.dispose(); }
});

test('Restricts the public proxy and retries a failed video without advancing', async ({page, playwright}) => {
  const researcher = await playwright.request.newContext();
  try {
    await login(researcher);
    const mode = await researcher.patch(admin + '/api/admin/settings', {headers, data: {realMode: true, confirmed: false}});
    expect(mode.status()).toBe(400);
    const denied = await page.request.get('/api/admin/sessions');
    expect(denied.status()).toBe(404);
    await page.goto('/');
    await acceptCode(page, await invite(researcher, `Retry-${unique().slice(0, 10)}`, 2));
    for (let i = 0; i < 3; i++) await proceed(page);
    await questionnaire(page);
    await proceed(page);
    for (let i = 0; i < 11; i++) await proceed(page);
    await page.route('**/api/study/media/*', route => route.abort('failed'), {times: 1});
    await proceed(page);
    await expect(page.getByText('Das Video konnte nicht geladen werden.')).toBeVisible();
    const before = await current(page);
    await page.getByRole('button', {name: 'Erneut versuchen'}).click();
    await expect(page.locator('video')).toBeVisible();
    expect((await current(page)).revision).toBe(before.revision);
    const media = before.step.video!.url;
    const partial = await page.request.get(media, {headers: {Range: 'bytes=0-31'}});
    expect(partial.status()).toBe(206);
    expect((await partial.body()).length).toBe(32);
    expect(partial.headers()['content-disposition']).toBeUndefined();
  } finally { await researcher.dispose(); }
});

test('Researcher sees updates and filters the session history', async ({page, playwright}) => {
  await page.goto(admin);
  const password = page.getByLabel('Passwort');
  await expect(password).toBeVisible();
  await expect(page.getByLabel('Benutzername')).toHaveCount(0);
  await password.fill(credentials.password);
  await page.getByRole('button', {name: 'Anmelden'}).click();
  await expect(page.getByText('Live verbunden')).toBeVisible();
  const participant = await playwright.request.newContext({baseURL: test.info().project.use.baseURL});
  try {
    const response = await participant.post('/api/study/sessions', {headers, data: {startKey: unique()}});
    expect(response.ok()).toBeTruthy();
    await expect(page.getByRole('link', {name: /^Sitzung \d+$/}).first()).toBeVisible();
    await page.screenshot({path: 'test-results/control-desktop.png'});
    await page.getByRole('link', {name: 'Sitzungen', exact: true}).click();
    await page.getByRole('searchbox').fill('keine-passende-sitzung');
    await expect(page.getByText('Keine passenden Sitzungen.')).toBeVisible();
    await page.getByRole('searchbox').fill('Sitzung ');
    await expect(page.getByRole('link', {name: /^Sitzung \d+$/}).first()).toBeVisible();
    await page.route('**/api/admin/live', route => route.abort());
    await page.getByRole('link', {name: 'Übersicht', exact: true}).click();
    await expect(page.getByText('Regelmäßige Abfrage')).toBeVisible();
    const another = await playwright.request.newContext({baseURL: test.info().project.use.baseURL});
    try {
      const firstTotal = Number(await page.locator('.counts dd').first().textContent());
      const started = await another.post('/api/study/sessions', {headers, data: {startKey: unique()}});
      expect(started.ok()).toBeTruthy();
      await expect(page.locator('.counts dd').first()).toHaveText(String(firstTotal + 1));
    } finally { await another.dispose(); }
  } finally { await participant.dispose(); }
});

test('Presents the introduction and illustrated explanations on desktop and mobile', async ({page, playwright}) => {
  const researcher = await playwright.request.newContext();
  try {
    await login(researcher);
    await page.setViewportSize({width: 1280, height: 800});
    await page.goto('/');
    await acceptCode(page, await invite(researcher, `Slides-${unique().slice(0, 10)}`));
    await expect(page.getByRole('heading', {name: 'Vor Beginn'})).toBeVisible();
    await expect(page.locator('.slide-lead')).toContainText('freiwillig');
    await expect(page.locator('.slide-note')).toContainText('Einverständniserklärung');
    await expect(page.locator('.slide-lead strong, .slide-note strong')).toHaveCount(0);
    await expect(page.locator('.slide-copy strong')).toContainText(['jederzeit ohne Angabe von Gründen abbrechen', '60 Minuten', 'Aufwandsentschädigung von 15 €']);
    await page.screenshot({path: 'test-results/slide-consent-desktop.png', animations: 'disabled'});

    await proceed(page);
    await expect(page.locator('.slide-copy ol > li')).toHaveCount(3);
    await expect(page.locator('.slide-note')).toContainText('keine Kontodaten');
    await expect(page.locator('.slide-note strong')).toHaveCount(0);
    await proceed(page);
    await expect(page.locator('.slide-copy ol > li')).toHaveCount(6);
    await expect(page.locator('.slide-copy ol strong')).toHaveCount(0);

    async function jump(position: number) {
      await page.getByRole('button', {name: 'Studienkonsole öffnen'}).click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Befehl').fill('jump ' + position);
      await dialog.getByRole('button', {name: 'Ausführen'}).click();
      await expect(dialog).not.toBeVisible();
    }

    await jump(9);
    await expect(page.getByRole('heading', {name: 'Formstrategie'})).toBeVisible();
    await expect(page.getByRole('img', {name: 'Illustration einer Brille und der Beispielgebärde'})).toBeVisible();
    await expect(page.locator('.example-caption strong')).toHaveText('BRILLE');
    const video = page.getByLabel('Video zur Gebärde');
    await expect(video).toBeVisible();
    const text = page.locator('.slide-copy');
    expect((await text.boundingBox())!.x).toBeLessThan((await video.boundingBox())!.x);
    await page.screenshot({path: 'test-results/slide-explanation-desktop.png', animations: 'disabled'});

    await page.setViewportSize({width: 390, height: 844});
    const textBox = (await text.boundingBox())!;
    expect((await video.boundingBox())!.y).toBeGreaterThanOrEqual(textBox.y + textBox.height);
    expect(await page.locator('.step-body').evaluate(region => region.scrollWidth <= region.clientWidth)).toBeTruthy();
    await expect(next(page)).toBeInViewport();
    await page.screenshot({path: 'test-results/slide-explanation-mobile.png', animations: 'disabled'});

    await jump(15);
    await expect(page.locator('.slide-copy ol > li')).toHaveText(['Handform', 'Handorientierung', 'Artikulationsort', 'Bewegung']);
    await expect(page.locator('.slide-note strong')).toHaveText('einem oder mehreren');
    await expect(page.locator('.slide-illustration')).toHaveCount(0);

    await jump(21);
    await page.setViewportSize({width: 1280, height: 720});
    const answer = page.getByLabel('Antwort:');
    await expect(answer).toBeVisible();
    expect((await answer.boundingBox())!.x).toBeGreaterThan((await video.boundingBox())!.x);
    await page.screenshot({path: 'test-results/slide-trial-desktop.png', animations: 'disabled'});

    await jump(groupOneTotal);
    await expect(page.getByRole('heading', {name: 'Vielen Dank für Ihre Teilnahme!'})).toBeVisible();
    const closingItems = page.locator('.slide-copy ul > li');
    await expect(closingItems).toHaveText([
      'Falls Sie Fragen zur Studie haben, können Sie diese jetzt gerne stellen.',
      'Bitte denken Sie daran, das Formular für die 15 € Aufwandsentschädigung vollständig auszufüllen, zu unterschreiben ' +
        'und mit einer separaten Info zu Ihren Kontodaten an arina.poluyanskaya@studium.uni-hamburg.de zu schicken.',
    ]);
    await expect(closingItems.nth(1).locator('strong')).toHaveText('15 € Aufwandsentschädigung');

    const fresh = await playwright.request.newContext({baseURL: test.info().project.use.baseURL});
    try {
      const response = await fresh.post('/api/study/sessions', {headers, data: {startKey: unique()}});
      expect(response.ok()).toBeTruthy();
      const code = await invite(researcher, `Comparison-${unique().slice(0, 10)}`, 2);
      const claim = await fresh.post('/api/study/session/access', {headers, data: {code, revision: 0}});
      expect(claim.ok()).toBeTruthy();
      const consent = await claim.json();
      const advance = await fresh.post('/api/study/session/advance', {headers,
        data: {stepId: consent.step.id, revision: consent.revision, draftSequence: 0, answers: {}}});
      expect(advance.ok()).toBeTruthy();
      const active = await advance.json();
      const jump = await fresh.post('/api/study/session/jump', {headers, data: {revision: active.revision, position: 5}});
      expect(jump.ok()).toBeTruthy();
      const blocks = (await jump.json()).step.slide.blocks;
      expect(blocks[0].items).toHaveLength(6);
      expect(blocks[0].items[2]).toContain('wissenschaftliche Datenerhebung');
    } finally { await fresh.dispose(); }
  } finally { await researcher.dispose(); }
});

test('Compact branding, rehearsal navigation, one-step correction and one-shot video', async ({page, playwright}) => {
  const researcher = await playwright.request.newContext();
  try {
    await login(researcher);
    await page.setViewportSize({width: 320, height: 700});
    await page.goto('/');
    const openConsole = page.getByRole('button', {name: 'Studienkonsole öffnen'});
    await expect(openConsole).toBeVisible();
    expect((await page.locator('.university').boundingBox())!.height).toBeLessThan(62);
    expect(await page.locator('body').evaluate(body => body.scrollWidth)).toBeLessThanOrEqual(320);
    await page.screenshot({path: 'test-results/compact-mobile.png', animations: 'disabled'});

    async function command(text: string) {
      await openConsole.click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Befehl').fill(text);
      await dialog.getByRole('button', {name: 'Ausführen'}).click();
      await expect(dialog).not.toBeVisible();
    }

    await openConsole.click();
    const commandInput = page.getByRole('dialog').getByLabel('Befehl');
    expect(await commandInput.getAttribute('placeholder')).toBeNull();
    await expect(page.getByRole('dialog')).not.toContainText(/jump|reset|Schritte/);
    await page.screenshot({path: 'test-results/study-command-mobile.png', animations: 'disabled'});
    await commandInput.fill('unknown');
    await page.getByRole('dialog').getByRole('button', {name: 'Ausführen'}).click();
    await expect(page.getByRole('dialog').getByRole('alert')).toHaveText('Unbekannter Befehl.');
    await page.getByRole('dialog').getByRole('button', {name: 'Schließen'}).click();
    await expect(page.getByRole('dialog')).not.toBeVisible();
    expect(await page.locator('.university-mark').evaluate(mark => {
      const logo = mark.querySelector('img')!;
      return Math.abs(mark.getBoundingClientRect().height - logo.getBoundingClientRect().height);
    })).toBeLessThan(1);

    await page.setViewportSize({width: 320, height: 480});
    await acceptCode(page, await invite(researcher, `Compact-${unique().slice(0, 10)}`));
    await proceed(page);
    await command('jump 6');
    await expect(page.getByText(`Schritt 6 von ${groupOneTotal}`)).toBeVisible();
    const body = page.locator('.step-body');
    await body.evaluate(region => { region.scrollTop = region.scrollHeight; });
    expect(await body.evaluate(region => region.scrollTop)).toBeGreaterThan(0);
    const footer = page.locator('.step-footer');
    const before = (await footer.boundingBox())!;
    expect(before.y + before.height).toBeLessThanOrEqual(480);

    let loadVideo!: () => void;
    const waitForVideo = new Promise<void>(resolve => { loadVideo = resolve; });
    await page.route('**/api/study/media/*', async route => {
      await waitForVideo;
      await route.continue();
    }, {times: 1});
    const stage = page.locator('.player-stage');
    let waitingHeight = 0;
    try {
      await command('jump 21');
      await expect(page.getByText(`Schritt 21 von ${groupOneTotal}`)).toBeVisible();
      await expect(stage.getByRole('status')).toContainText('Das nächste Video wird geladen');
      await expect.poll(() => body.evaluate(region => region.scrollTop)).toBe(0);
      expect(await page.evaluate(() => window.scrollY)).toBe(0);
      expect((await footer.boundingBox())!.y).toBeCloseTo(before.y);
      waitingHeight = (await stage.boundingBox())!.height;
      await page.screenshot({path: 'test-results/study-loading-mobile.png', animations: 'disabled'});
    } finally { loadVideo(); }
    const video = page.locator('video');
    await expect(video).toBeVisible();
    expect((await stage.boundingBox())!.height).toBeCloseTo(waitingHeight);
    expect((await footer.boundingBox())!.y).toBeCloseTo(before.y);
    await page.setViewportSize({width: 320, height: 700});
    expect(await video.evaluate((player: HTMLVideoElement) => ({
      autoplay: player.autoplay, loop: player.loop,
      contextMenuBlocked: !player.dispatchEvent(new MouseEvent('contextmenu', {bubbles: true, cancelable: true})),
      noDownload: player.getAttribute('controlslist')?.includes('nodownload'),
    }))).toEqual({autoplay: true, loop: false, contextMenuBlocked: true, noDownload: true});
    await expect.poll(() => video.evaluate((player: HTMLVideoElement) => player.ended)).toBe(true);
    await page.getByRole('button', {name: 'Video neu starten'}).click();
    await expect.poll(() => video.evaluate((player: HTMLVideoElement) => !player.ended && player.currentTime < player.duration)).toBe(true);

    await page.getByLabel('Antwort:').fill('Erste Antwort');
    await proceed(page);
    await page.getByLabel('Antwort:').fill('Aktueller Entwurf');
    await page.getByRole('button', {name: 'Zurück'}).click();
    await expect(page.getByLabel('Antwort:')).toHaveValue('Erste Antwort');
    await expect(page.getByRole('button', {name: 'Zurück'})).toHaveCount(0);
    await page.reload();
    await expect(page.getByLabel('Antwort:')).toHaveValue('Erste Antwort');
    await page.getByLabel('Antwort:').fill('Korrigierte Antwort');
    await proceed(page);
    await expect(page.getByLabel('Antwort:')).toHaveValue('Aktueller Entwurf');
    await expect(page.getByRole('button', {name: 'Zurück'})).toHaveCount(0);

    await page.setViewportSize({width: 1280, height: 720});
    const controlPage = await page.context().newPage();
    try {
      await controlPage.goto(admin);
      await controlPage.getByLabel('Passwort').fill(credentials.password);
      await controlPage.getByRole('button', {name: 'Anmelden'}).click();
      const session = controlPage.locator('.overview-grid .active');
      await expect(session.getByRole('heading', {name: 'Aktuelle Sitzung'})).toBeVisible();

      await command(`jump ${groupOneTotal}`);
      await expect(page.getByRole('heading', {name: 'Vielen Dank für Ihre Teilnahme!'})).toBeVisible();
      await expect(session.getByRole('heading', {name: 'Studie abgeschlossen'})).toBeVisible();
      await expect(session.getByRole('progressbar')).toHaveAttribute('value', '100');
      await expect(session.getByText(`Schritt ${groupOneTotal} von ${groupOneTotal}`, {exact: false})).toBeVisible();
      await controlPage.screenshot({path: 'test-results/study-completed-dashboard.png', animations: 'disabled'});
    } finally { await controlPage.close(); }
    await command('reset');
    await expect(page.getByRole('heading', {name: 'Wahrnehmung und Interpretation von Gebärden'})).toBeVisible();
    await page.screenshot({path: 'test-results/compact-desktop.png', animations: 'disabled'});
    await page.reload();
    await expect(page.getByRole('heading', {name: 'Wahrnehmung und Interpretation von Gebärden'})).toBeVisible();
  } finally { await researcher.dispose(); }
});

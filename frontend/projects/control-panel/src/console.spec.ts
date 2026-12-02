import { describe, expect, it } from 'vitest';
import { filterSessions, overviewSession, type Summary } from './console';

const create = (number: number, name: string, patch: Partial<Summary> = {}): Summary => ({
  id: String(number), number, identifier: name + '#' + number, participantName: name, status: 'IN_PROGRESS',
  condition: 'WITH_EXPLANATION', realMode: false, workflowVersion: '1.0.0', questionnaireVersion: '1.0.0',
  stepId: 'study-1', stepTitle: 'Gebärde 1:', section: 'STUDY_QUESTION', gesture: 1, position: 16, total: 106, progress: 15,
  createdAt: '2026-12-02T13:00:00Z', lastActivity: '2026-12-02T13:10:00Z', completedAt: null, expiresAt: '',
  connected: true, answers: 4, videoState: null, recentErrors: [], ...patch,
});
describe('Researcher history', () => {
  const sessions = [create(1, 'Jörg Müller'), create(2, 'Élodie Żak', {status: 'COMPLETED', progress: 100,
    createdAt: '2026-12-01T13:00:00Z', condition: 'WITHOUT_EXPLANATION'})];
  it('matches Unicode names and composes status, date and condition filters', () => {
    expect(filterSessions(sessions, 'MÜLLER', 'IN_PROGRESS', 'WITH_EXPLANATION', '2026-12-02', '2026-12-02', 'start'))
      .toEqual([sessions[0]]);
    expect(filterSessions(sessions, 'MÜLLER', 'COMPLETED', '', '', '', 'start')).toEqual([]);
  });
  it('sorts without mutating the source array', () => {
    expect(filterSessions(sessions, '', '', '', '', '', 'progress').map(session => session.number)).toEqual([2, 1]);
    expect(sessions.map(session => session.number)).toEqual([1, 2]);
  });
});

describe('Featured session', () => {
  const completed = create(1, 'Élodie Żak', {status: 'COMPLETED', progress: 100, connected: false,
    completedAt: '2026-12-02T13:25:00Z'});
  const abandonedWelcome = create(3, 'uninitialized', {status: 'UNINITIALIZED', participantName: null,
    connected: false, lastActivity: '2026-12-02T13:30:00Z'});

  it('shows the completion ahead of earlier activity and a disconnected welcome session', () => {
    const earlier = create(2, 'Jörg Müller', {lastActivity: '2026-12-02T13:24:59Z'});
    expect(overviewSession([abandonedWelcome, earlier, completed])).toBe(completed);
    expect(overviewSession([abandonedWelcome])).toBeUndefined();
  });

  it('continues to show a new session when it has newer activity', () => {
    const newSession = {...abandonedWelcome, connected: true};
    expect(overviewSession([newSession, completed])).toBe(newSession);
  });
});

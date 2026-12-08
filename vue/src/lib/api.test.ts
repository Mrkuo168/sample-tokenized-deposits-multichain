import { afterEach, describe, expect, it, vi } from 'vitest';
import { api } from './api';
import { authorizationHeader, setCredential, settings } from './settings';

describe('api client', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    setCredential('');
  });

  it('builds Authorization headers per mode', () => {
    expect(authorizationHeader('bearer', 'abc')).toBe('Bearer abc');
    expect(authorizationHeader('basic', 'maker:pw')).toBe(`Basic ${btoa('maker:pw')}`);
    expect(authorizationHeader('bearer', '')).toBeUndefined();
  });

  it('sends the credential and query parameters', async () => {
    settings.apiBaseUrl = '/api';
    settings.authMode = 'bearer';
    setCredential('jwt-1');
    const fetchMock = vi.fn(async () => new Response(JSON.stringify({ executed: true }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    await expect(api.isExecuted('CANTON', '0x' + '11'.repeat(32))).resolves.toBe(true);
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toContain('/api/chain/executed?chain=CANTON&instructionId=0x11');
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer jwt-1');
  });

  it('surfaces server errors and auth failures', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ error: 'Only entity CA can mint' }), { status: 400 })));
    await expect(api.mint({ amount: '1', toParty: '0x1' })).rejects.toThrow('Only entity CA can mint');
    vi.stubGlobal('fetch', vi.fn(async () => new Response('', { status: 403 })));
    await expect(api.getInstructions()).rejects.toThrow('role does not allow');
  });
});

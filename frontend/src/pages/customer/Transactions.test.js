import { describe, expect, it } from 'vitest';
import { filterQuery } from './Transactions.jsx';

describe('transaction filters', () => {
  it('sends only the filters that are filled in, trimmed', () => {
    const q = new URLSearchParams(filterQuery({ q: '  ravi ', direction: 'CREDIT', type: '', status: '', from: '2026-06-01', to: '', min: '', max: '500' }, 2));
    expect(Object.fromEntries(q)).toEqual({ page: '2', size: '20', q: 'ravi', direction: 'CREDIT', from: '2026-06-01', max: '500' });
  });
});

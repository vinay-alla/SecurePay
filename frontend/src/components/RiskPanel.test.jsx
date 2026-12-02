import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import RiskPanel from './RiskPanel.jsx';

afterEach(cleanup);

const risk = {
  ruleScore: 60, mlProbability: 0.39, modelVersion: 'random_forest-1', finalScore: 72, level: 'HIGH', decision: 'HOLD',
  reasons: [
    '+25 Unusually large amount: ₹9,000.00 is 5.9x your recent average',
    '+20 New recipient: first payment to an account that is not in your saved beneficiaries',
  ],
};

describe('RiskPanel', () => {
  it('shows the score, the decision and every reason', () => {
    render(<RiskPanel risk={risk} />);
    expect(screen.getByText('72')).toBeTruthy();
    expect(screen.getByText('Held for fraud analyst review')).toBeTruthy();
    expect(screen.getByText('Unusually large amount')).toBeTruthy();
    expect(screen.getByText('+25')).toBeTruthy();
    expect(screen.getByText('New recipient')).toBeTruthy();
    expect(screen.getByRole('meter').getAttribute('aria-valuenow')).toBe('72');
  });

  it('says when the ML layer was not used', () => {
    render(<RiskPanel risk={{ ...risk, mlProbability: null, reasons: ['No risk indicators detected'] }} />);
    expect(screen.getByText(/ML layer offline or disabled/)).toBeTruthy();
    expect(screen.getByText('OK')).toBeTruthy();
  });

  it("lists the model's top SHAP reasons separately from the rule reasons", () => {
    render(<RiskPanel risk={{ ...risk, modelReasons: ["Amount vs usual spend: 5.9× the sender's average", 'Recipient: first payment to this recipient'] }} />);
    expect(screen.getByText(/Model's top reasons/)).toBeTruthy();
    expect(screen.getByText('#1')).toBeTruthy();
    expect(screen.getByText('Amount vs usual spend')).toBeTruthy();
    expect(screen.getByText(/5\.9× the sender's average/)).toBeTruthy();
  });

  it('renders nothing without an assessment', () => {
    const { container } = render(<RiskPanel risk={null} />);
    expect(container.innerHTML).toBe('');
  });
});

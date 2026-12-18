import { Component } from 'react';

/** Shows a message with a way out when a page crashes or fails to download, instead of a blank screen. */
export default class ErrorBoundary extends Component {
  state = { failed: false };

  static getDerivedStateFromError() {
    return { failed: true };
  }

  render() {
    if (!this.state.failed) return this.props.children;
    return (
      <div role="alert" className="mx-auto my-16 max-w-md rounded-2xl border border-slate-200 bg-surface p-6 text-center">
        <h1 className="text-lg font-semibold text-slate-900">This page stopped working</h1>
        <p className="mt-2 text-sm text-slate-600">
          Reload to continue. If you were making a payment, check Transactions before paying again.
        </p>
        <button onClick={() => window.location.reload()}
                className="mt-4 rounded-lg bg-primary px-4 py-2 text-sm font-semibold text-primary-fg hover:bg-primary-hover">
          Reload
        </button>
      </div>
    );
  }
}

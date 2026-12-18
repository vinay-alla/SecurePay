import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import App from './App.jsx';
import ErrorBoundary from './components/ErrorBoundary.jsx';
import { AuthProvider } from './context/AuthContext.jsx';
import { FeedbackProvider } from './context/Feedback.jsx';
import { LiveProvider } from './context/Live.jsx';
import { PreferencesProvider } from './context/Preferences.jsx';
import './index.css';

ReactDOM.createRoot(document.getElementById('root')).render(
  <React.StrictMode>
    <ErrorBoundary>
      <BrowserRouter>
        <PreferencesProvider>
          <FeedbackProvider>
            <AuthProvider>
              <LiveProvider>
                <App />
              </LiveProvider>
            </AuthProvider>
          </FeedbackProvider>
        </PreferencesProvider>
      </BrowserRouter>
    </ErrorBoundary>
  </React.StrictMode>,
);

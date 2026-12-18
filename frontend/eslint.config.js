import js from '@eslint/js';
import globals from 'globals';
import reactHooks from 'eslint-plugin-react-hooks';
import reactRefresh from 'eslint-plugin-react-refresh';

export default [
  { ignores: ['dist', 'coverage'] },
  js.configs.recommended,
  reactHooks.configs.flat.recommended,
  {
    files: ['**/*.{js,jsx}'],
    languageOptions: {
      ecmaVersion: 'latest',
      sourceType: 'module',
      globals: { ...globals.browser },
      parserOptions: { ecmaFeatures: { jsx: true } },
    },
    plugins: { 'react-refresh': reactRefresh },
    rules: {
      'no-unused-vars': ['error', { varsIgnorePattern: '^[A-Z_]', argsIgnorePattern: '^_' }],
      // React calls whatever an effect returns as its cleanup. Browsers may return a Promise from calls such as
      // scrollIntoView, which then crashes the app, so effects need braces (or return a named cleanup function).
      'no-restricted-syntax': ['error', {
        selector: "CallExpression[callee.name='useEffect'] > ArrowFunctionExpression[body.type!='BlockStatement'][body.type!='Identifier']",
        message: 'Use braces: the value this effect returns would be called as its cleanup function.',
      }],
      // Files such as ui.jsx deliberately export small helpers next to components; that only costs a full
      // reload instead of a hot update in development, so it is not worth splitting them up.
      'react-refresh/only-export-components': 'off',
    },
  },
  {
    files: ['**/*.test.{js,jsx}', 'vite.config.js', 'eslint.config.js'],
    languageOptions: { globals: { ...globals.node } },
  },
];

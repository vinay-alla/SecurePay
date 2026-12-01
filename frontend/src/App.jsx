import { lazy, Suspense } from 'react';
import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { useAuth } from './context/AuthContext.jsx';
import Layout from './components/Layout.jsx';
import { Loading } from './components/ui.jsx';
import Landing from './pages/Landing.jsx';
import { ForgotPassword, Login, Register } from './pages/Auth.jsx';
// The screens people open most are bundled up front; everything else (and the whole admin portal)
// is loaded on demand, so customers never download the fraud-operations code.
import Dashboard from './pages/customer/Dashboard.jsx';
import Pay from './pages/customer/Pay.jsx';

const named = (loader, name) => lazy(() => loader().then((m) => ({ default: m[name] })));

const Accounts = lazy(() => import('./pages/customer/Accounts.jsx'));
const People = lazy(() => import('./pages/customer/People.jsx'));
const PersonThread = named(() => import('./pages/customer/People.jsx'), 'PersonThread');
const Requests = lazy(() => import('./pages/customer/Requests.jsx'));
const Payments = lazy(() => import('./pages/customer/Payments.jsx'));
const QrPay = lazy(() => import('./pages/customer/QrPay.jsx'));
const Cards = lazy(() => import('./pages/customer/Cards.jsx'));
const Schedules = lazy(() => import('./pages/customer/Schedules.jsx'));
const Beneficiaries = lazy(() => import('./pages/customer/Beneficiaries.jsx'));
const Transactions = lazy(() => import('./pages/customer/Transactions.jsx'));
const TransactionDetail = named(() => import('./pages/customer/Transactions.jsx'), 'TransactionDetail');
const Planning = lazy(() => import('./pages/customer/Planning.jsx'));
const Notifications = lazy(() => import('./pages/customer/Notifications.jsx'));
const Support = lazy(() => import('./pages/customer/Support.jsx'));
const Security = lazy(() => import('./pages/customer/Security.jsx'));

const AdminOverview = lazy(() => import('./pages/admin/Overview.jsx'));
const ReviewQueue = lazy(() => import('./pages/admin/ReviewQueue.jsx'));
const Cases = lazy(() => import('./pages/admin/Cases.jsx'));
const CaseDetail = named(() => import('./pages/admin/Cases.jsx'), 'CaseDetail');
const SupportDesk = lazy(() => import('./pages/admin/SupportDesk.jsx'));
const AdminTransactions = lazy(() => import('./pages/admin/AdminTransactions.jsx'));
const Customers = lazy(() => import('./pages/admin/Customers.jsx'));
const Network = lazy(() => import('./pages/admin/Network.jsx'));
const MlMonitoring = lazy(() => import('./pages/admin/MlMonitoring.jsx'));
const SimulationLab = lazy(() => import('./pages/admin/SimulationLab.jsx'));
const Rules = lazy(() => import('./pages/admin/Rules.jsx'));
const AuditLog = lazy(() => import('./pages/admin/AuditLog.jsx'));

/** Old "Send money" links (and QR codes) keep working: they open the Pay screen with the same details. */
function SendRedirect() {
  const { search } = useLocation();
  return <Navigate to={`/app/pay${search}`} replace />;
}

function RequireRole({ admin, children }) {
  const { user, isAdmin } = useAuth();
  if (!user) return <Navigate to="/login" replace />;
  if (admin && !isAdmin) return <Navigate to="/app" replace />;
  if (!admin && isAdmin) return <Navigate to="/admin" replace />;
  return children;
}

/** Wraps a lazily loaded page so only the content area shows a skeleton while it downloads. */
const page = (el) => <Suspense fallback={<Loading rows={5} />}>{el}</Suspense>;

export default function App() {
  return (
    <Routes>
      <Route path="/" element={<Landing />} />
      <Route path="/login" element={<Login />} />
      <Route path="/register" element={<Register />} />
      <Route path="/forgot-password" element={<ForgotPassword />} />

      <Route path="/app" element={<RequireRole><Layout /></RequireRole>}>
        <Route index element={<Dashboard />} />
        <Route path="pay" element={<Pay />} />
        <Route path="send" element={<SendRedirect />} />
        <Route path="accounts" element={page(<Accounts />)} />
        <Route path="people" element={page(<People />)} />
        <Route path="people/:id" element={page(<PersonThread />)} />
        <Route path="requests" element={page(<Requests />)} />
        <Route path="payments" element={page(<Payments />)} />
        <Route path="qr" element={page(<QrPay />)} />
        <Route path="cards" element={page(<Cards />)} />
        <Route path="schedules" element={page(<Schedules />)} />
        <Route path="beneficiaries" element={page(<Beneficiaries />)} />
        <Route path="transactions" element={page(<Transactions />)} />
        <Route path="transactions/:id" element={page(<TransactionDetail />)} />
        <Route path="planning" element={page(<Planning />)} />
        <Route path="notifications" element={page(<Notifications />)} />
        <Route path="support" element={page(<Support />)} />
        <Route path="security" element={page(<Security />)} />
      </Route>

      <Route path="/admin" element={<RequireRole admin><Layout admin /></RequireRole>}>
        <Route index element={page(<AdminOverview />)} />
        <Route path="review" element={page(<ReviewQueue />)} />
        <Route path="cases" element={page(<Cases />)} />
        <Route path="cases/:id" element={page(<CaseDetail />)} />
        <Route path="support" element={page(<SupportDesk />)} />
        <Route path="transactions" element={page(<AdminTransactions />)} />
        <Route path="customers" element={page(<Customers />)} />
        <Route path="network" element={page(<Network />)} />
        <Route path="ml" element={page(<MlMonitoring />)} />
        <Route path="lab" element={page(<SimulationLab />)} />
        <Route path="rules" element={page(<Rules />)} />
        <Route path="audit" element={page(<AuditLog />)} />
      </Route>

      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

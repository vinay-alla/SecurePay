import { Navigate, Route, Routes } from 'react-router-dom';
import { useAuth } from './context/AuthContext.jsx';
import Layout from './components/Layout.jsx';
import Landing from './pages/Landing.jsx';
import { ForgotPassword, Login, Register } from './pages/Auth.jsx';
import Dashboard from './pages/customer/Dashboard.jsx';
import Accounts from './pages/customer/Accounts.jsx';
import SendMoney from './pages/customer/SendMoney.jsx';
import Payments from './pages/customer/Payments.jsx';
import QrPay from './pages/customer/QrPay.jsx';
import Cards from './pages/customer/Cards.jsx';
import Schedules from './pages/customer/Schedules.jsx';
import Beneficiaries from './pages/customer/Beneficiaries.jsx';
import Transactions, { TransactionDetail } from './pages/customer/Transactions.jsx';
import Planning from './pages/customer/Planning.jsx';
import Notifications from './pages/customer/Notifications.jsx';
import Support from './pages/customer/Support.jsx';
import Security from './pages/customer/Security.jsx';
import AdminOverview from './pages/admin/Overview.jsx';
import ReviewQueue from './pages/admin/ReviewQueue.jsx';
import Cases, { CaseDetail } from './pages/admin/Cases.jsx';
import SupportDesk from './pages/admin/SupportDesk.jsx';
import AdminTransactions from './pages/admin/AdminTransactions.jsx';
import Customers from './pages/admin/Customers.jsx';
import Network from './pages/admin/Network.jsx';
import MlMonitoring from './pages/admin/MlMonitoring.jsx';
import SimulationLab from './pages/admin/SimulationLab.jsx';
import Rules from './pages/admin/Rules.jsx';
import AuditLog from './pages/admin/AuditLog.jsx';

function RequireRole({ admin, children }) {
  const { user, isAdmin } = useAuth();
  if (!user) return <Navigate to="/login" replace />;
  if (admin && !isAdmin) return <Navigate to="/app" replace />;
  if (!admin && isAdmin) return <Navigate to="/admin" replace />;
  return children;
}

export default function App() {
  return (
    <Routes>
      <Route path="/" element={<Landing />} />
      <Route path="/login" element={<Login />} />
      <Route path="/register" element={<Register />} />
      <Route path="/forgot-password" element={<ForgotPassword />} />

      <Route path="/app" element={<RequireRole><Layout /></RequireRole>}>
        <Route index element={<Dashboard />} />
        <Route path="accounts" element={<Accounts />} />
        <Route path="send" element={<SendMoney />} />
        <Route path="payments" element={<Payments />} />
        <Route path="qr" element={<QrPay />} />
        <Route path="cards" element={<Cards />} />
        <Route path="schedules" element={<Schedules />} />
        <Route path="beneficiaries" element={<Beneficiaries />} />
        <Route path="transactions" element={<Transactions />} />
        <Route path="transactions/:id" element={<TransactionDetail />} />
        <Route path="planning" element={<Planning />} />
        <Route path="notifications" element={<Notifications />} />
        <Route path="support" element={<Support />} />
        <Route path="security" element={<Security />} />
      </Route>

      <Route path="/admin" element={<RequireRole admin><Layout admin /></RequireRole>}>
        <Route index element={<AdminOverview />} />
        <Route path="review" element={<ReviewQueue />} />
        <Route path="cases" element={<Cases />} />
        <Route path="cases/:id" element={<CaseDetail />} />
        <Route path="support" element={<SupportDesk />} />
        <Route path="transactions" element={<AdminTransactions />} />
        <Route path="customers" element={<Customers />} />
        <Route path="network" element={<Network />} />
        <Route path="ml" element={<MlMonitoring />} />
        <Route path="lab" element={<SimulationLab />} />
        <Route path="rules" element={<Rules />} />
        <Route path="audit" element={<AuditLog />} />
      </Route>

      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

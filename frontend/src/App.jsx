import { Navigate, Route, Routes } from 'react-router-dom';
import { useAuth } from './context/AuthContext.jsx';
import Layout from './components/Layout.jsx';
import Landing from './pages/Landing.jsx';
import { Login, Register } from './pages/Auth.jsx';
import Dashboard from './pages/customer/Dashboard.jsx';
import Accounts from './pages/customer/Accounts.jsx';
import SendMoney from './pages/customer/SendMoney.jsx';
import Beneficiaries from './pages/customer/Beneficiaries.jsx';
import Transactions, { TransactionDetail } from './pages/customer/Transactions.jsx';
import Notifications from './pages/customer/Notifications.jsx';
import Security from './pages/customer/Security.jsx';
import AdminOverview from './pages/admin/Overview.jsx';
import ReviewQueue from './pages/admin/ReviewQueue.jsx';
import AdminTransactions from './pages/admin/AdminTransactions.jsx';
import Customers from './pages/admin/Customers.jsx';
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

      <Route path="/app" element={<RequireRole><Layout /></RequireRole>}>
        <Route index element={<Dashboard />} />
        <Route path="accounts" element={<Accounts />} />
        <Route path="send" element={<SendMoney />} />
        <Route path="beneficiaries" element={<Beneficiaries />} />
        <Route path="transactions" element={<Transactions />} />
        <Route path="transactions/:id" element={<TransactionDetail />} />
        <Route path="notifications" element={<Notifications />} />
        <Route path="security" element={<Security />} />
      </Route>

      <Route path="/admin" element={<RequireRole admin><Layout admin /></RequireRole>}>
        <Route index element={<AdminOverview />} />
        <Route path="review" element={<ReviewQueue />} />
        <Route path="transactions" element={<AdminTransactions />} />
        <Route path="customers" element={<Customers />} />
        <Route path="rules" element={<Rules />} />
        <Route path="audit" element={<AuditLog />} />
      </Route>

      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

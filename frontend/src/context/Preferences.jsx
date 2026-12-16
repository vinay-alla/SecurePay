import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';

// ------------------------------------------------------------------ translations
// Navigation, page titles and common actions are translated. Longer help text stays in English for now.
const dictionaries = {
  en: {
    'nav.dashboard': 'Home', 'nav.pay': 'Pay & transfer', 'nav.people': 'People', 'nav.requests': 'Requests', 'nav.scan': 'Scan', 'nav.me': 'Me', 'nav.accounts': 'Accounts', 'nav.send': 'Send money', 'nav.payments': 'Pay bills & shops',
    'nav.qr': 'QR pay', 'nav.cards': 'Cards', 'nav.schedules': 'Scheduled', 'nav.beneficiaries': 'Beneficiaries',
    'nav.transactions': 'Transactions', 'nav.planning': 'Budgets & goals', 'nav.notifications': 'Notifications',
    'nav.support': 'Help & support', 'nav.security': 'Security & profile',
    'nav.group.money': 'Money', 'nav.group.pay': 'Pay', 'nav.group.plan': 'Plan', 'nav.group.account': 'Account',
    'nav.overview': 'Overview', 'nav.review': 'Review queue', 'nav.cases': 'Fraud cases', 'nav.desk': 'Support desk',
    'nav.monitor': 'Transactions', 'nav.customers': 'Customers', 'nav.network': 'Fraud network', 'nav.ml': 'ML monitoring',
    'nav.lab': 'Simulation lab', 'nav.rules': 'Fraud rules', 'nav.audit': 'Audit log',
    'nav.group.ops': 'Operations', 'nav.group.intel': 'Intelligence', 'nav.group.config': 'Configuration',
    'top.simulation': 'Simulation · all money is virtual', 'top.signout': 'Sign out', 'top.theme': 'Toggle dark mode',
    'top.language': 'Language', 'top.live': 'Live', 'top.connecting': 'Connecting…',
    'top.live.on': 'Updates appear here the moment they happen', 'top.live.off': 'Reconnecting. Until then, pages refresh every 30 seconds',
    'common.save': 'Save', 'common.cancel': 'Cancel', 'common.confirm': 'Confirm', 'common.loading': 'Loading…',
    'common.viewAll': 'View all', 'common.manage': 'Manage', 'common.back': 'Back',
    'dash.hello': 'Hello', 'dash.subtitle': 'Here is where your money stands today.', 'dash.available': 'Available to spend',
    'dash.in': 'Money in (30 days)', 'dash.out': 'Money out (30 days)', 'dash.health': 'Financial health',
    'dash.quick': 'Quick actions', 'dash.recent': 'Recent activity', 'dash.cashflow': 'Daily cash flow',
    'dash.byCategory': 'Spending by category',
  },
  hi: {
    'nav.dashboard': 'होम', 'nav.pay': 'भुगतान करें', 'nav.people': 'लोग', 'nav.requests': 'अनुरोध', 'nav.scan': 'स्कैन', 'nav.me': 'मैं', 'nav.accounts': 'खाते', 'nav.send': 'पैसे भेजें', 'nav.payments': 'बिल और दुकानें',
    'nav.qr': 'QR भुगतान', 'nav.cards': 'कार्ड', 'nav.schedules': 'निर्धारित भुगतान', 'nav.beneficiaries': 'लाभार्थी',
    'nav.transactions': 'लेन-देन', 'nav.planning': 'बजट और लक्ष्य', 'nav.notifications': 'सूचनाएँ',
    'nav.support': 'सहायता', 'nav.security': 'सुरक्षा और प्रोफ़ाइल',
    'nav.group.money': 'पैसा', 'nav.group.pay': 'भुगतान', 'nav.group.plan': 'योजना', 'nav.group.account': 'खाता',
    'nav.overview': 'अवलोकन', 'nav.review': 'समीक्षा कतार', 'nav.cases': 'धोखाधड़ी मामले', 'nav.desk': 'सहायता डेस्क',
    'nav.monitor': 'लेन-देन', 'nav.customers': 'ग्राहक', 'nav.network': 'धोखाधड़ी नेटवर्क', 'nav.ml': 'ML निगरानी',
    'nav.lab': 'सिमुलेशन लैब', 'nav.rules': 'धोखाधड़ी नियम', 'nav.audit': 'ऑडिट लॉग',
    'nav.group.ops': 'संचालन', 'nav.group.intel': 'विश्लेषण', 'nav.group.config': 'सेटिंग्स',
    'top.simulation': 'सिमुलेशन · सारा पैसा आभासी है', 'top.signout': 'साइन आउट', 'top.theme': 'डार्क मोड बदलें',
    'top.language': 'भाषा', 'top.live': 'लाइव', 'top.connecting': 'कनेक्ट हो रहा है…',
    'top.live.on': 'अपडेट तुरंत यहाँ दिखते हैं', 'top.live.off': 'फिर से कनेक्ट हो रहा है। तब तक पेज हर 30 सेकंड में रीफ़्रेश होते हैं',
    'common.save': 'सहेजें', 'common.cancel': 'रद्द करें', 'common.confirm': 'पुष्टि करें', 'common.loading': 'लोड हो रहा है…',
    'common.viewAll': 'सभी देखें', 'common.manage': 'प्रबंधित करें', 'common.back': 'वापस',
    'dash.hello': 'नमस्ते', 'dash.subtitle': 'आज आपके पैसों की स्थिति यह है।', 'dash.available': 'खर्च के लिए उपलब्ध',
    'dash.in': 'आय (30 दिन)', 'dash.out': 'खर्च (30 दिन)', 'dash.health': 'वित्तीय स्वास्थ्य',
    'dash.quick': 'त्वरित कार्य', 'dash.recent': 'हाल की गतिविधि', 'dash.cashflow': 'दैनिक नकदी प्रवाह',
    'dash.byCategory': 'श्रेणी के अनुसार खर्च',
  },
  te: {
    'nav.dashboard': 'హోమ్', 'nav.pay': 'చెల్లించండి', 'nav.people': 'వ్యక్తులు', 'nav.requests': 'అభ్యర్థనలు', 'nav.scan': 'స్కాన్', 'nav.me': 'నేను', 'nav.accounts': 'ఖాతాలు', 'nav.send': 'డబ్బు పంపండి', 'nav.payments': 'బిల్లులు & షాపులు',
    'nav.qr': 'QR చెల్లింపు', 'nav.cards': 'కార్డులు', 'nav.schedules': 'షెడ్యూల్ చెల్లింపులు', 'nav.beneficiaries': 'లబ్ధిదారులు',
    'nav.transactions': 'లావాదేవీలు', 'nav.planning': 'బడ్జెట్ & లక్ష్యాలు', 'nav.notifications': 'నోటిఫికేషన్లు',
    'nav.support': 'సహాయం', 'nav.security': 'భద్రత & ప్రొఫైల్',
    'nav.group.money': 'డబ్బు', 'nav.group.pay': 'చెల్లింపు', 'nav.group.plan': 'ప్రణాళిక', 'nav.group.account': 'ఖాతా',
    'nav.overview': 'అవలోకనం', 'nav.review': 'సమీక్ష క్యూ', 'nav.cases': 'మోసం కేసులు', 'nav.desk': 'సహాయ డెస్క్',
    'nav.monitor': 'లావాదేవీలు', 'nav.customers': 'కస్టమర్లు', 'nav.network': 'మోసం నెట్‌వర్క్', 'nav.ml': 'ML పర్యవేక్షణ',
    'nav.lab': 'సిమ్యులేషన్ ల్యాబ్', 'nav.rules': 'మోసం నియమాలు', 'nav.audit': 'ఆడిట్ లాగ్',
    'nav.group.ops': 'కార్యకలాపాలు', 'nav.group.intel': 'విశ్లేషణ', 'nav.group.config': 'సెట్టింగ్‌లు',
    'top.simulation': 'సిమ్యులేషన్ · డబ్బంతా వర్చువల్', 'top.signout': 'సైన్ అవుట్', 'top.theme': 'డార్క్ మోడ్ మార్చండి',
    'top.language': 'భాష', 'top.live': 'లైవ్', 'top.connecting': 'కనెక్ట్ అవుతోంది…',
    'top.live.on': 'అప్‌డేట్‌లు వెంటనే ఇక్కడ కనిపిస్తాయి', 'top.live.off': 'మళ్లీ కనెక్ట్ అవుతోంది. అప్పటి వరకు పేజీలు ప్రతి 30 సెకన్లకు రీఫ్రెష్ అవుతాయి',
    'common.save': 'సేవ్ చేయండి', 'common.cancel': 'రద్దు', 'common.confirm': 'నిర్ధారించండి', 'common.loading': 'లోడ్ అవుతోంది…',
    'common.viewAll': 'అన్నీ చూడండి', 'common.manage': 'నిర్వహించండి', 'common.back': 'వెనుకకు',
    'dash.hello': 'నమస్కారం', 'dash.subtitle': 'ఈ రోజు మీ డబ్బు పరిస్థితి ఇది.', 'dash.available': 'ఖర్చుకు అందుబాటులో',
    'dash.in': 'ఆదాయం (30 రోజులు)', 'dash.out': 'ఖర్చు (30 రోజులు)', 'dash.health': 'ఆర్థిక ఆరోగ్యం',
    'dash.quick': 'త్వరిత చర్యలు', 'dash.recent': 'ఇటీవలి కార్యకలాపం', 'dash.cashflow': 'రోజువారీ నగదు ప్రవాహం',
    'dash.byCategory': 'వర్గం వారీగా ఖర్చు',
  },
};

export const LANGUAGES = [
  { code: 'en', label: 'English' },
  { code: 'te', label: 'తెలుగు' },
  { code: 'hi', label: 'हिन्दी' },
];

function stored(key, fallback) {
  try {
    return localStorage.getItem(key) || fallback;
  } catch {
    return fallback;
  }
}

function store(key, value) {
  try {
    localStorage.setItem(key, value);
  } catch {
    /* storage unavailable: preference lasts for this tab only */
  }
}

const PreferencesContext = createContext(null);

export function PreferencesProvider({ children }) {
  const [language, setLanguageState] = useState(() => stored('securepay.lang', 'en'));
  const [theme, setThemeState] = useState(() =>
    stored('securepay.theme', 'light'));

  useEffect(() => {
    document.documentElement.classList.toggle('dark', theme === 'dark');
  }, [theme]);

  useEffect(() => {
    document.documentElement.lang = language;
  }, [language]);

  const setLanguage = useCallback((code) => {
    if (!dictionaries[code]) return;
    setLanguageState(code);
    store('securepay.lang', code);
  }, []);

  const toggleTheme = useCallback(() => {
    setThemeState((t) => {
      const next = t === 'dark' ? 'light' : 'dark';
      store('securepay.theme', next);
      return next;
    });
  }, []);

  const t = useCallback((key) => dictionaries[language]?.[key] ?? dictionaries.en[key] ?? key, [language]);

  const value = useMemo(() => ({ language, setLanguage, theme, toggleTheme, t }), [language, setLanguage, theme, toggleTheme, t]);
  return <PreferencesContext.Provider value={value}>{children}</PreferencesContext.Provider>;
}

export const usePreferences = () => useContext(PreferencesContext);
export const useT = () => useContext(PreferencesContext).t;

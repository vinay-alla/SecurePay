import { avatarColor, initials } from '../services/api.js';
import Icon from './icons.jsx';

/** Round initials avatar. Merchants get a shop badge, scam-reported people a red ring. */
export default function Avatar({ name, id, merchant = false, danger = false, size = 'md' }) {
  const sizes = { sm: 'h-9 w-9 text-xs', md: 'h-11 w-11 text-sm', lg: 'h-16 w-16 text-lg' };
  return (
    <span className="relative inline-flex shrink-0">
      <span className={`flex items-center justify-center rounded-full font-semibold ${sizes[size]} ${avatarColor(id ?? name)} ${danger ? 'ring-2 ring-rose-500 ring-offset-2 ring-offset-surface' : ''}`}>
        {initials(name)}
      </span>
      {merchant && (
        <span className="absolute -bottom-0.5 -right-0.5 flex h-5 w-5 items-center justify-center rounded-full bg-surface text-emerald-600 shadow" title="Verified merchant">
          <Icon name="shieldCheck" className="h-3.5 w-3.5" />
        </span>
      )}
    </span>
  );
}

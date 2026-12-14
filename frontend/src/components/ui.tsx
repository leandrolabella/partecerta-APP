import { useEffect, useId, useRef, useState, type ButtonHTMLAttributes, type InputHTMLAttributes, type ReactNode } from 'react';
import { errorMessage } from '../api/client';
import { initials, personColor } from '../lib/colors';
import { formatCents } from '../lib/money';
import { Icon, type IconName } from './Icon';

export function Spinner({ label = 'Carregando' }: { label?: string }) {
  return <span className="spinner" role="status" aria-label={label} />;
}

export function FullPageSpinner() {
  return (
    <div className="full-page-center">
      <Spinner />
    </div>
  );
}

type ButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: 'primary' | 'secondary' | 'danger' | 'danger-ghost' | 'ghost' | 'lime' | 'ink';
  icon?: IconName;
  busy?: boolean;
};

export function Button({ variant = 'primary', icon, busy, children, className = '', disabled, ...rest }: ButtonProps) {
  return (
    <button className={`btn btn-${variant} ${className}`} disabled={disabled || busy} aria-busy={busy} {...rest}>
      {busy ? <Spinner label="Aguarde" /> : icon && <Icon name={icon} size={18} />}
      {children}
    </button>
  );
}

export function IconButton({ icon, label, ...rest }: ButtonHTMLAttributes<HTMLButtonElement> & { icon: IconName; label: string }) {
  return (
    <button className="icon-btn" aria-label={label} title={label} {...rest}>
      <Icon name={icon} />
    </button>
  );
}

/** Rótulo + controle + mensagem de erro/ajuda, com os ids ligados para leitores de tela. */
export function Field({
  label,
  error,
  hint,
  children,
}: {
  label: string;
  error?: string;
  hint?: ReactNode;
  children: (props: { id: string; 'aria-invalid'?: boolean; 'aria-describedby'?: string }) => ReactNode;
}) {
  const id = useId();
  const descId = `${id}-desc`;
  return (
    <div className={`field ${error ? 'field-error' : ''}`}>
      <label htmlFor={id}>{label}</label>
      {children({ id, 'aria-invalid': error ? true : undefined, 'aria-describedby': error || hint ? descId : undefined })}
      {(error || hint) && (
        <p id={descId} className={error ? 'field-msg error' : 'field-msg'}>
          {error ?? hint}
        </p>
      )}
    </div>
  );
}

/** Campo de senha com o botão de olho para conferir o que foi digitado. */
export function PasswordInput(props: Omit<InputHTMLAttributes<HTMLInputElement>, 'type'>) {
  const [visible, setVisible] = useState(false);
  return (
    <div className="password-input">
      <input {...props} type={visible ? 'text' : 'password'} autoCapitalize="none" autoCorrect="off" spellCheck={false} />
      <IconButton
        type="button"
        icon={visible ? 'eyeOff' : 'eye'}
        label={visible ? 'Ocultar senha' : 'Mostrar senha'}
        aria-controls={props.id}
        // não tira o foco do campo: no celular, o teclado continua aberto
        onMouseDown={(e) => e.preventDefault()}
        onClick={() => setVisible((v) => !v)}
      />
    </div>
  );
}

/** Campo de dinheiro estilo maquininha: os dígitos entram pela direita (digitar 1234 = 12,34). */
export function MoneyInput({
  cents,
  onChange,
  hero,
  ...rest
}: {
  cents: number;
  onChange: (cents: number) => void;
  hero?: boolean;
  id?: string;
  'aria-invalid'?: boolean;
  'aria-describedby'?: string;
}) {
  return (
    <div className={hero ? 'money-input money-hero' : 'money-input'}>
      <span aria-hidden="true">R$</span>
      <input
        {...rest}
        inputMode="numeric"
        autoComplete="off"
        value={formatCents(cents)}
        onChange={(e) => {
          const digits = e.target.value.replace(/\D/g, '').slice(0, 12);
          onChange(Number(digits || '0'));
        }}
      />
    </div>
  );
}

export function ErrorState({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  return (
    <div className="state-box" role="alert">
      <p>{errorMessage(error)}</p>
      {onRetry && (
        <Button variant="secondary" onClick={onRetry}>
          Tentar de novo
        </Button>
      )}
    </div>
  );
}

export function EmptyState({ icon, title, children }: { icon: IconName; title: string; children?: ReactNode }) {
  return (
    <div className="state-box empty">
      <span className="empty-icon">
        <Icon name={icon} size={28} />
      </span>
      <h3>{title}</h3>
      {children}
    </div>
  );
}

export function Alert({ children, tone = 'error' }: { children: ReactNode; tone?: 'error' | 'success' }) {
  return (
    <div className={`alert alert-${tone}`} role={tone === 'error' ? 'alert' : 'status'}>
      {children}
    </div>
  );
}

/** Diálogo modal com <dialog> nativo (foco preso, Esc fecha, fundo inerte). */
export function Modal({ open, title, onClose, children }: { open: boolean; title: string; onClose: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);
  return (
    <dialog
      ref={ref}
      className="modal"
      onClose={onClose}
      onClick={(e) => e.target === ref.current && onClose()}
      aria-labelledby="modal-title"
    >
      <div className="modal-body">
        <header className="modal-header">
          <h2 id="modal-title">{title}</h2>
          <IconButton icon="close" label="Fechar" onClick={onClose} type="button" />
        </header>
        {open && children}
      </div>
    </dialog>
  );
}

/** Confirmação para ações destrutivas. onConfirm pode lançar erro: ele aparece dentro do diálogo. */
export function ConfirmDialog({
  open,
  title,
  message,
  confirmLabel,
  onConfirm,
  onClose,
}: {
  open: boolean;
  title: string;
  message: ReactNode;
  confirmLabel: string;
  onConfirm: () => Promise<void>;
  onClose: () => void;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();
  useEffect(() => {
    if (open) setError(undefined);
  }, [open]);
  return (
    <Modal open={open} title={title} onClose={onClose}>
      <div className="stack">
        <p>{message}</p>
        {error !== undefined && <Alert>{errorMessage(error)}</Alert>}
        <div className="row-end">
          <Button variant="secondary" type="button" onClick={onClose}>
            Cancelar
          </Button>
          <Button
            variant="danger"
            type="button"
            busy={busy}
            onClick={async () => {
              setBusy(true);
              try {
                await onConfirm();
                onClose();
              } catch (err) {
                setError(err);
              } finally {
                setBusy(false);
              }
            }}
          >
            {confirmLabel}
          </Button>
        </div>
      </div>
    </Modal>
  );
}

/** Fatia uma lista em páginas. A página fica dentro do intervalo quando a lista encolhe. */
export function usePages<T>(items: T[], perPage: number) {
  const [page, setPage] = useState(0);
  const pages = Math.max(1, Math.ceil(items.length / perPage));
  const current = Math.min(page, pages - 1);
  return {
    page: current,
    pages,
    setPage,
    /** Vai para a página em que está o item de índice {@code index}. */
    showIndex: (index: number) => setPage(Math.floor(index / perPage)),
    visible: items.slice(current * perPage, (current + 1) * perPage),
    from: current * perPage + 1,
    to: Math.min(items.length, (current + 1) * perPage),
  };
}

/** Páginas a mostrar: a primeira, a última e as vizinhas da atual; "gap" vira reticências. */
function pageItems(page: number, pages: number): (number | 'gap')[] {
  const keep = new Set([0, pages - 1, page - 1, page, page + 1].filter((n) => n >= 0 && n < pages));
  const sorted = [...keep].sort((a, b) => a - b);
  const out: (number | 'gap')[] = [];
  sorted.forEach((n, i) => {
    if (i > 0 && n - sorted[i - 1] > 1) out.push('gap');
    out.push(n);
  });
  return out;
}

/** Navegação entre páginas de uma lista: anterior, números (com reticências), próxima e "1–12 de 50". */
export function Pagination({
  page,
  pages,
  onChange,
  summary,
  label,
}: {
  page: number;
  pages: number;
  onChange: (page: number) => void;
  summary: string;
  label: string;
}) {
  const nav = useRef<HTMLElement>(null);
  if (pages <= 1) return null;
  const go = (n: number) => {
    onChange(n);
    // volta para o começo da lista: a seção em que ela está, ou o topo da página
    const section = nav.current?.closest('section');
    if (section) section.scrollIntoView({ behavior: 'smooth', block: 'start' });
    else window.scrollTo({ top: 0, behavior: 'smooth' });
  };
  return (
    <nav className="pagination" aria-label={label} ref={nav}>
      <button type="button" className="icon-btn" aria-label="Página anterior" disabled={page === 0} onClick={() => go(page - 1)}>
        <Icon name="chevronLeft" size={18} />
      </button>
      <span className="pagination-pages">
        {pageItems(page, pages).map((n, i) =>
          n === 'gap' ? (
            <span key={`gap-${i}`} className="pagination-gap" aria-hidden="true">
              …
            </span>
          ) : (
            <button
              key={n}
              type="button"
              aria-label={`Página ${n + 1} de ${pages}`}
              aria-current={n === page ? 'page' : undefined}
              onClick={() => go(n)}
            >
              {n + 1}
            </button>
          ),
        )}
      </span>
      <button type="button" className="icon-btn" aria-label="Próxima página" disabled={page === pages - 1} onClick={() => go(page + 1)}>
        <Icon name="chevronRight" size={18} />
      </button>
      <span className="pagination-summary" aria-live="polite">
        {summary}
      </span>
    </nav>
  );
}

/** Campo de busca pequeno, para filtrar listas longas. */
export function SearchInput({ value, onChange, placeholder, label }: { value: string; onChange: (v: string) => void; placeholder: string; label: string }) {
  return (
    <label className="search-input">
      <Icon name="search" size={18} />
      <input type="search" aria-label={label} placeholder={placeholder} value={value} onChange={(e) => onChange(e.target.value)} />
    </label>
  );
}

/** Bolinha com as iniciais na cor da pessoa. */
/** Até 3 avatares sobrepostos e um "+N" para o resto: as pessoas de uma compra dividida. */
export function AvatarStack({
  people,
  size = 36,
}: {
  people: { id: number; name: string; owner: boolean }[];
  size?: number;
}) {
  if (people.length === 1) {
    const p = people[0];
    return <Avatar name={p.owner ? 'Você' : p.name} color={personColor(p.id, p.owner)} size={size} />;
  }
  const shown = people.slice(0, people.length > 3 ? 2 : 3);
  const rest = people.length - shown.length;
  return (
    <span className="avatar-stack" style={{ ['--size' as string]: `${size}px` }} aria-hidden="true">
      {shown.map((p) => (
        <Avatar key={p.id} name={p.owner ? 'Você' : p.name} color={personColor(p.id, p.owner)} size={size * 0.8} />
      ))}
      {rest > 0 && <span className="avatar-bubble avatar-more" style={{ width: size * 0.8, height: size * 0.8, fontSize: size * 0.28 }}>+{rest}</span>}
    </span>
  );
}

export function Avatar({ name, color, size = 36 }: { name: string; color: string; size?: number }) {
  return (
    <span className="avatar-bubble" style={{ background: color, width: size, height: size, fontSize: size * 0.38 }} aria-hidden="true">
      {initials(name)}
    </span>
  );
}

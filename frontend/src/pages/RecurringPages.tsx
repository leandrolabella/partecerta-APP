import { useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { ApiError, errorMessage } from '../api/client';
import { cardsApi, peopleApi, recurringApi } from '../api/endpoints';
import type { Recurring } from '../api/types';
import { Icon } from '../components/Icon';
import {
  Alert,
  Avatar,
  AvatarStack,
  Button,
  ConfirmDialog,
  EmptyState,
  ErrorState,
  Field,
  IconButton,
  Modal,
  MoneyInput,
  Pagination,
  SearchInput,
  Spinner,
  usePages,
} from '../components/ui';
import { joinNames, searchKey, splitShares } from '../lib/billing';
import { personColor } from '../lib/colors';
import { formatMoney } from '../lib/money';
import { addMonths, currentMonth, monthLabel, shortMonthLabel } from '../lib/months';
import { useLoad } from '../lib/useLoad';
import { PurchaseForm, priceNow } from './NewPurchasePage';

/** Situação da cobrança em relação ao acerto deste mês. */
type Status =
  | { kind: 'future' }
  | { kind: 'active'; index: number }
  | { kind: 'ended'; canceled: boolean };

function statusOf(r: Recurring, today = currentMonth()): Status {
  if (r.lastMonth !== null && r.lastMonth < today) return { kind: 'ended', canceled: r.endMonth !== null };
  if (r.firstMonth > today) return { kind: 'future' };
  return { kind: 'active', index: monthsBetween(r.firstMonth, today) };
}

function monthsBetween(from: string, to: string): number {
  const [fy, fm] = from.split('-').map(Number);
  const [ty, tm] = to.split('-').map(Number);
  return (ty - fy) * 12 + (tm - fm);
}

/** Meses de `from` a `to`, inclusive. */
function monthRange(from: string, to: string): string[] {
  const n = monthsBetween(from, to);
  return Array.from({ length: Math.max(n + 1, 0) }, (_, i) => addMonths(from, i));
}

/** "Sem prazo", "12 cobranças · abr/26 a mar/27"... */
function termLabel(r: Recurring): string {
  if (r.chargeCount === null) return 'Sem prazo';
  return `${r.chargeCount} cobranças · ${shortMonthLabel(r.firstMonth)} a ${shortMonthLabel(addMonths(r.firstMonth, r.chargeCount - 1))}`;
}

function statusLabel(r: Recurring, status: Status): string {
  switch (status.kind) {
    case 'future':
      return `Começa no acerto de ${shortMonthLabel(r.firstMonth)}`;
    case 'active':
      if (r.chargeCount !== null) return `Cobrança ${status.index + 1} de ${r.chargeCount}`;
      return r.endMonth ? `Até ${shortMonthLabel(r.endMonth)}` : 'Todo mês';
    case 'ended':
      return `${status.canceled ? 'Encerrada' : 'Terminou'} em ${shortMonthLabel(r.lastMonth!)}`;
  }
}

/* ------------------------------------------------------------------ lista */

export function RecurringListPage() {
  const flash = (useLocation().state as { flash?: string } | null)?.flash;
  const data = useLoad(() => recurringApi.list(), []);
  const [query, setQuery] = useState('');

  if (data.error) return <ErrorState error={data.error} onRetry={data.reload} />;
  if (!data.data)
    return (
      <div className="page-spinner">
        <Spinner />
      </div>
    );

  const all = data.data.map((r) => ({ r, status: statusOf(r) }));
  // a busca olha a descrição, o cartão e os nomes de quem divide
  const key = searchKey(query);
  const found = key
    ? all.filter(({ r }) =>
        [r.description, r.cardNickname, ...r.people.map((p) => (p.owner ? 'Você' : p.name))].some((t) => searchKey(t).includes(key)),
      )
    : all;
  const running = found.filter((x) => x.status.kind !== 'ended');
  const ended = found.filter((x) => x.status.kind === 'ended');
  const monthly = all
    .filter((x) => x.status.kind !== 'ended')
    .filter((x) => x.status.kind === 'active')
    .reduce((sum, x) => sum + Math.round(priceNow(x.r) * 100), 0);

  return (
    <div className="page">
      <div className="page-head">
        <div>
          <span className="kicker">Assinaturas e mensalidades</span>
          <h1 className="display">Recorrentes</h1>
        </div>
        <Link to="/nova-compra?tipo=recorrente" className="btn btn-ink">
          <Icon name="plus" size={20} /> Nova recorrente
        </Link>
      </div>
      {flash && <Alert tone="success">{flash}</Alert>}

      {all.length === 0 ? (
        <EmptyState icon="repeat" title="Nenhuma cobrança recorrente">
          <p>
            Cadastre aqui o que cai todo mês no cartão: uma assinatura de streaming (sem prazo) ou a mensalidade de um curso
            (com número de cobranças). Elas entram sozinhas em cada acerto.
          </p>
          <Link to="/nova-compra?tipo=recorrente" className="btn btn-ink">
            Cadastrar recorrente
          </Link>
        </EmptyState>
      ) : (
        <>
          {all.length > SEARCH_FROM && (
            <SearchInput
              label="Buscar recorrente"
              placeholder="Buscar por nome, cartão ou pessoa"
              value={query}
              onChange={setQuery}
            />
          )}
          {found.length === 0 && (
            <p className="muted">
              Nenhuma recorrente com "{query.trim()}".{' '}
              <button type="button" className="link-btn" onClick={() => setQuery('')}>
                Limpar busca
              </button>
            </p>
          )}
          {running.length > 0 && (
            <section className="recurring-section" aria-labelledby="rec-ativas">
              <div className="section-head">
                <h2 id="rec-ativas">Ativas</h2>
                {key ? (
                  <span className="muted small">{running.length} encontradas</span>
                ) : (
                  monthly > 0 && <span className="muted small">{formatMoney(monthly / 100)} por mês</span>
                )}
              </div>
              <RecurringList key={key} items={running} label="Páginas de recorrentes ativas" />
            </section>
          )}
          {ended.length > 0 && (
            <section className="recurring-section" aria-labelledby="rec-encerradas">
              <div className="section-head">
                <h2 id="rec-encerradas">Encerradas</h2>
              </div>
              <RecurringList key={key} items={ended} label="Páginas de recorrentes encerradas" />
            </section>
          )}
        </>
      )}
    </div>
  );
}

/** Recorrentes por página, em cada seção. */
const RECURRING_PER_PAGE = 20;
/** A partir de quantas recorrentes aparece a busca. */
const SEARCH_FROM = 8;

function RecurringList({ items, label }: { items: { r: Recurring; status: Status }[]; label: string }) {
  const paged = usePages(items, RECURRING_PER_PAGE);
  return (
    <>
    <ul className="recurring-list">
      {paged.visible.map(({ r, status }, i) => (
        <li key={r.id} className={status.kind === 'ended' ? 'recurring-ended' : undefined} style={{ ['--i' as string]: i }}>
          <Link to={`/recorrentes/${r.id}`} className="recurring-row">
            <AvatarStack people={r.people} size={40} />
            <span className="recurring-main">
              <span className="recurring-desc">{r.description}</span>
              <span className="recurring-meta">
                {r.cardNickname}
                {r.people.length > 1 && <span className="split-names" title={joinNames(r.people)}>dividida: {joinNames(r.people)}</span>}
                <span className={status.kind === 'active' ? 'pill pill-lime pill-icon' : 'pill pill-icon'}>
                  <Icon name="repeat" size={12} />
                  {statusLabel(r, status)}
                </span>
              </span>
            </span>
            <span className="recurring-amount-col">
              {formatMoney(priceNow(r))}
              <small>por mês</small>
            </span>
          </Link>
        </li>
      ))}
    </ul>
    <Pagination
      page={paged.page}
      pages={paged.pages}
      onChange={paged.setPage}
      label={label}
      summary={`${paged.from}–${paged.to} de ${items.length}`}
    />
    </>
  );
}

/* ---------------------------------------------------------------- detalhe */

export function RecurringPage() {
  const id = Number(useParams().id);
  const navigate = useNavigate();
  const { flash } = (useLocation().state as { flash?: string } | null) ?? {};
  const data = useLoad(() => recurringApi.get(id), [id]);
  const [current, setCurrent] = useState<Recurring>();
  const [notice, setNotice] = useState<string>();
  const [dialog, setDialog] = useState<'price' | 'end' | 'delete' | null>(null);
  const [actionError, setActionError] = useState<unknown>();

  if (data.error) return <ErrorState error={data.error} onRetry={data.reload} />;
  if (!data.data)
    return (
      <div className="page-spinner">
        <Spinner />
      </div>
    );

  const r = current && current.id === id ? current : data.data;
  const today = currentMonth();
  const status = statusOf(r, today);
  const amountNow = priceNow(r, today);
  const shared = r.people.length > 1;
  const shares = splitShares(Math.round(amountNow * 100), r.people.length);
  const nowPrice = [...r.prices].reverse().find((p) => p.fromMonth <= today) ?? r.prices[0];
  const charged = r.chargeCount === null ? 0 : Math.min(Math.max(monthsBetween(r.firstMonth, today) + 1, 0), r.chargeCount);
  const day = Number(r.startDate.slice(8));

  function updated(next: Recurring, message: string) {
    setCurrent(next);
    setNotice(message);
    setActionError(undefined);
  }

  async function reactivate() {
    try {
      updated(await recurringApi.end(r.id, null), `"${r.description}" voltou a entrar nos acertos.`);
    } catch (err) {
      setActionError(err);
    }
  }

  async function removePrice(priceId: number) {
    try {
      updated(await recurringApi.removePrice(r.id, priceId), 'Mudança de valor desfeita.');
    } catch (err) {
      setActionError(err);
    }
  }

  return (
    <div className="page narrow">
      <Link to="/recorrentes" className="back-link">
        <Icon name="arrowLeft" size={18} /> Recorrentes
      </Link>

      {(notice ?? flash) && <Alert tone="success">{notice ?? flash}</Alert>}
      {actionError !== undefined && <Alert>{errorMessage(actionError)}</Alert>}

      <article className="ticket">
        <header className="ticket-head">
          <AvatarStack people={r.people} size={56} />
          <div>
            <span className="kicker">{r.cardNickname}</span>
            <h1>{r.description}</h1>
            <p className="muted">
              {joinNames(r.people)} · todo dia {day}
            </p>
          </div>
        </header>

        <p className="ticket-total">
          {formatMoney(amountNow)}
          <small>/mês</small>
        </p>
        <p className="ticket-sub">
          {termLabel(r)}
          {shared && ` · dividida entre ${r.people.length} pessoas`}
        </p>

        {status.kind === 'ended' ? (
          <p className="status-banner">
            <Icon name="check" size={18} />
            {status.canceled
              ? `Encerrada: o último acerto com ela foi o de ${monthLabel(r.lastMonth!).toLowerCase()}.`
              : `Terminou: todas as ${r.chargeCount} cobranças já entraram nos acertos.`}
          </p>
        ) : (
          <p className="status-banner">
            <Icon name="repeat" size={18} />
            {status.kind === 'future'
              ? `Começa no acerto de ${monthLabel(r.firstMonth).toLowerCase()}.`
              : r.endMonth
                ? `Encerrada: a última cobrança entra no acerto de ${monthLabel(r.endMonth).toLowerCase()}.`
                : r.lastMonth
                ? `${statusLabel(r, status)}. A última entra no acerto de ${monthLabel(r.lastMonth).toLowerCase()}.`
                : 'Entra em todo acerto até você encerrar.'}
          </p>
        )}

        {r.chargeCount !== null && (
          <div className="progress" aria-label={`${charged} de ${r.chargeCount} cobranças até o acerto deste mês`}>
            <span style={{ width: `${(charged / r.chargeCount) * 100}%` }} />
          </div>
        )}

        {shared && (
          <ul className="share-list" aria-label="Parte de cada pessoa por mês">
            {r.people.map((p, i) => (
              <li key={p.id}>
                <Avatar name={p.owner ? 'Você' : p.name} color={personColor(p.id, p.owner)} size={32} />
                <span>{p.owner ? 'Você' : p.name}</span>
                <strong>{formatMoney(shares[i] / 100)}</strong>
              </li>
            ))}
          </ul>
        )}

        <div className="section-head" style={{ marginTop: 18 }}>
          <h2>Valores</h2>
          <button type="button" className="link-btn" onClick={() => setDialog('price')}>
            Mudar valor
          </button>
        </div>
        <ul className="price-history">
          {r.prices.map((p, i) => (
            <li key={p.id} className={p.id === nowPrice.id && status.kind !== 'ended' ? 'price-now' : undefined}>
              <span className="price-month">
                <span>{i === 0 ? 'Desde o início' : `A partir de ${shortMonthLabel(p.fromMonth)}`}</span>
                <small>acerto de {monthLabel(p.fromMonth).toLowerCase()}</small>
              </span>
              <strong>{formatMoney(p.amount)}</strong>
              {i > 0 && (
                <IconButton icon="trash" label={`Desfazer a mudança de ${shortMonthLabel(p.fromMonth)}`} onClick={() => removePrice(p.id)} />
              )}
            </li>
          ))}
        </ul>
      </article>

      <div className="ticket-actions">
        <Link to={`/recorrentes/${r.id}/editar`} className="btn btn-ink">
          <Icon name="edit" size={18} /> Editar
        </Link>
        {r.endMonth !== null ? (
          <Button variant="secondary" icon="repeat" onClick={reactivate}>
            Reativar
          </Button>
        ) : (
          status.kind !== 'ended' && (
            <Button variant="secondary" icon="close" onClick={() => setDialog('end')}>
              Encerrar
            </Button>
          )
        )}
        <Button variant="danger-ghost" icon="trash" onClick={() => setDialog('delete')}>
          Excluir
        </Button>
      </div>

      <Modal open={dialog === 'price'} title="Mudar valor" onClose={() => setDialog(null)}>
        <PriceForm
          recurring={r}
          onDone={(next, message) => {
            updated(next, message);
            setDialog(null);
          }}
        />
      </Modal>

      <Modal open={dialog === 'end'} title="Encerrar cobrança" onClose={() => setDialog(null)}>
        <EndForm
          recurring={r}
          onDone={(next, message) => {
            updated(next, message);
            setDialog(null);
          }}
        />
      </Modal>

      <ConfirmDialog
        open={dialog === 'delete'}
        title="Excluir recorrente?"
        message={
          <>
            "{r.description}" sai de todos os acertos, inclusive dos que já passaram. Se você só parou de pagar, use
            Encerrar: assim o histórico fica. Não dá para desfazer.
          </>
        }
        confirmLabel="Excluir"
        onClose={() => setDialog(null)}
        onConfirm={async () => {
          await recurringApi.remove(r.id);
          navigate('/recorrentes', { replace: true, state: { flash: `"${r.description}" foi excluída.` } });
        }}
      />
    </div>
  );
}

/** Novo valor a partir de um acerto; os anteriores ficam como estavam. */
function PriceForm({ recurring: r, onDone }: { recurring: Recurring; onDone: (r: Recurring, message: string) => void }) {
  const today = currentMonth();
  const options = monthRange(r.firstMonth, addMonths(r.firstMonth > today ? r.firstMonth : today, 24));
  const [from, setFrom] = useState(r.firstMonth > today ? r.firstMonth : today);
  const [cents, setCents] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();
  const apiError = error instanceof ApiError ? error : undefined;
  const tooSmall = cents > 0 && cents < r.people.length;

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(undefined);
    try {
      const next = await recurringApi.setPrice(r.id, from, cents / 100);
      onDone(next, `A partir do acerto de ${monthLabel(from).toLowerCase()}, "${r.description}" passa a ser ${formatMoney(cents / 100)}.`);
    } catch (err) {
      setError(err);
      setBusy(false);
    }
  }

  return (
    <form className="stack" onSubmit={submit} noValidate>
      {error !== undefined && apiError?.code !== 'VALIDATION_ERROR' && <Alert>{errorMessage(error)}</Alert>}
      <Field
        label="Novo valor por mês"
        error={apiError?.fieldError('amount') ?? (tooSmall ? 'Valor pequeno demais para dividir assim.' : undefined)}
      >
        {(p) => <MoneyInput {...p} cents={cents} onChange={setCents} />}
      </Field>
      <Field
        label="A partir de qual acerto?"
        error={apiError?.fieldError('fromMonth')}
        hint="Os acertos anteriores continuam com o valor antigo."
      >
        {(p) => (
          <select {...p} value={from} onChange={(e) => setFrom(e.target.value)}>
            {options.map((m) => (
              <option key={m} value={m}>
                {monthLabel(m)}
              </option>
            ))}
          </select>
        )}
      </Field>
      <div className="row-end">
        <Button type="submit" variant="ink" busy={busy} disabled={cents === 0 || tooSmall}>
          Salvar novo valor
        </Button>
      </div>
    </form>
  );
}

/** Escolhe o último acerto com a cobrança (ex.: cancelou o streaming e a última fatura foi a deste mês). */
function EndForm({ recurring: r, onDone }: { recurring: Recurring; onDone: (r: Recurring, message: string) => void }) {
  const today = currentMonth();
  const until = r.lastMonth ?? addMonths(r.firstMonth > today ? r.firstMonth : today, 24);
  const options = monthRange(r.firstMonth, until);
  const [last, setLast] = useState(options.includes(today) ? today : options[0]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(undefined);
    try {
      const next = await recurringApi.end(r.id, last);
      onDone(next, `"${r.description}" foi encerrada. O último acerto com ela é o de ${monthLabel(last).toLowerCase()}.`);
    } catch (err) {
      setError(err);
      setBusy(false);
    }
  }

  return (
    <form className="stack" onSubmit={submit} noValidate>
      {error !== undefined && <Alert>{errorMessage(error)}</Alert>}
      <Field label="Último acerto com a cobrança" hint="Dos acertos seguintes ela sai. Dá para reativar depois.">
        {(p) => (
          <select {...p} value={last} onChange={(e) => setLast(e.target.value)}>
            {options.map((m) => (
              <option key={m} value={m}>
                {monthLabel(m)}
              </option>
            ))}
          </select>
        )}
      </Field>
      <div className="row-end">
        <Button type="submit" variant="ink" busy={busy}>
          Encerrar
        </Button>
      </div>
    </form>
  );
}

/* ----------------------------------------------------------------- edição */

export function EditRecurringPage() {
  const id = Number(useParams().id);
  const data = useLoad(() => Promise.all([recurringApi.get(id), cardsApi.list(), peopleApi.list()]), [id]);

  if (data.error) return <ErrorState error={data.error} onRetry={data.reload} />;
  if (!data.data)
    return (
      <div className="page-spinner">
        <Spinner />
      </div>
    );
  const [recurring, cards, people] = data.data;
  return <PurchaseForm cards={cards} people={people} editingRecurring={recurring} />;
}

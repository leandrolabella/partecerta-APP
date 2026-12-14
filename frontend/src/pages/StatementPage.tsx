import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import { cardsApi, statementsApi } from '../api/endpoints';
import type { Card, PersonTotal, Statement } from '../api/types';
import { Icon } from '../components/Icon';
import { Alert, AvatarStack, Button, EmptyState, ErrorState, Spinner } from '../components/ui';
import { joinNames } from '../lib/billing';
import { personColor } from '../lib/colors';
import { formatMoney } from '../lib/money';
import { useCountUp } from '../lib/motion';
import { addMonths, currentMonth, formatDate, formatShortDate, isValidMonth, monthLabel, parseMonth, shortMonthLabel } from '../lib/months';
import { useLoad } from '../lib/useLoad';
import { useMediaQuery } from '../lib/useMediaQuery';

/** Quantos meses a linha do tempo mostra antes e depois do mês "âncora". */
const BEFORE = 5;
const AFTER = 6;
/** No computador, as pessoas aparecem em páginas de 4 ao lado do total (o 2×2 à direita do bento). */
const PEOPLE_PER_PAGE = 4;

export function StatementPage() {
  const cards = useLoad(() => cardsApi.list(), []);

  if (cards.error) return <ErrorState error={cards.error} onRetry={cards.reload} />;
  if (!cards.data) return <PageSpinner />;
  if (cards.data.length === 0) {
    return (
      <div className="page">
        <EmptyState icon="card" title="Comece pelo seu cartão">
          <p>Informe o dia em que a fatura fecha e o dia em que ela vence. Assim o Parte Certa sabe em qual fatura cai cada parcela.</p>
          <Link to="/cartoes?novo=1" className="btn btn-ink">
            Cadastrar cartão
          </Link>
        </EmptyState>
      </div>
    );
  }
  return <Acerto cards={cards.data} />;
}

function Acerto({ cards }: { cards: Card[] }) {
  const [params, setParams] = useSearchParams();
  const flash = (useLocation().state as { flash?: string } | null)?.flash;
  const month = isValidMonth(params.get('mes')) ? params.get('mes')! : currentMonth();
  const cardId = Number(params.get('cartao')) || null;
  const [personFilter, setPersonFilter] = useState<number | null>(null);

  // A linha do tempo fica parada enquanto o mês escolhido estiver dentro dela; senão, recentra.
  const [anchor, setAnchor] = useState(month);
  const months = useMemo(() => Array.from({ length: BEFORE + AFTER + 1 }, (_, i) => addMonths(anchor, i - BEFORE)), [anchor]);
  useEffect(() => {
    if (!months.includes(month)) setAnchor(month);
  }, [month, months]);

  const statements = useLoad(
    () => Promise.all(months.map((m) => (cardId ? statementsApi.ofCard(cardId, m) : statementsApi.ofUser(m)))),
    [months, cardId],
  );

  function update(next: { mes?: string; cartao?: number | null }) {
    const p = new URLSearchParams(params);
    if (next.mes !== undefined) p.set('mes', next.mes);
    if (next.cartao !== undefined) {
      if (next.cartao) p.set('cartao', String(next.cartao));
      else p.delete('cartao');
    }
    setPersonFilter(null);
    setParams(p, { replace: true });
  }

  const all = statements.data;
  const statement = all?.[months.indexOf(month)];

  return (
    <div className="page">
      {flash && <Alert tone="success">{flash}</Alert>}

      <div className={cards.length > 3 ? 'acerto-head is-stacked' : 'acerto-head'}>
        <div>
          <span className="kicker">Acerto do mês</span>
          <h1 className="display">{monthLabel(month)}</h1>
        </div>
        <div className="card-switch" role="group" aria-label="Filtrar por cartão">
          <button aria-pressed={cardId === null} onClick={() => update({ cartao: null })}>
            Todos
          </button>
          {cards.map((c) => (
            <button key={c.id} title={c.nickname} aria-pressed={cardId === c.id} onClick={() => update({ cartao: c.id })}>
              {c.nickname}
            </button>
          ))}
        </div>
      </div>

      {statements.error ? (
        <ErrorState error={statements.error} onRetry={statements.reload} />
      ) : !all || !statement ? (
        <PageSpinner />
      ) : (
        <>
          <Timeline months={months} statements={all} selected={month} onSelect={(m) => update({ mes: m })} />
          <div className={statements.loading ? 'bento is-reloading' : 'bento'} key={`${month}-${cardId}`}>
            <HeroTile statement={statement} filtered={cardId !== null} />
            <PeoplePanel
              statement={statement}
              cardId={cardId}
              personFilter={personFilter}
              onToggle={(id) => setPersonFilter(personFilter === id ? null : id)}
            />
          </div>
          {statement.items.length > 0 && (
            <Extrato statement={statement} personFilter={personFilter} showCard={cardId === null} onClear={() => setPersonFilter(null)} />
          )}
        </>
      )}
    </div>
  );
}

/** Faixa de meses com uma mini barra do total de cada um. Tocar troca o mês. */
function Timeline({
  months,
  statements,
  selected,
  onSelect,
}: {
  months: string[];
  statements: Statement[];
  selected: string;
  onSelect: (month: string) => void;
}) {
  const max = Math.max(1, ...statements.map((s) => s.total));
  const ref = useRef<HTMLDivElement>(null);
  const today = currentMonth();

  useEffect(() => {
    const el = ref.current?.querySelector<HTMLElement>('[aria-current="true"]');
    el?.scrollIntoView({ inline: 'center', block: 'nearest', behavior: 'smooth' });
  }, [selected]);

  return (
    <div className="timeline-wrap">
      <button className="timeline-arrow" aria-label="Mês anterior" onClick={() => onSelect(addMonths(selected, -1))}>
        <Icon name="chevronLeft" />
      </button>
      <div className="timeline" ref={ref} role="list" aria-label="Faturas por mês">
        {months.map((m, i) => {
          const total = statements[i].total;
          const { month } = parseMonth(m);
          return (
            <button
              key={m}
              role="listitem"
              className={`timeline-month ${m === today ? 'is-today' : ''}`}
              aria-current={m === selected}
              aria-label={`${monthLabel(m)}: ${formatMoney(total)}`}
              onClick={() => onSelect(m)}
            >
              <span className="timeline-bar">
                <span style={{ height: `${Math.max(total > 0 ? 8 : 0, (total / max) * 100)}%`, ['--i' as string]: i }} />
              </span>
              <span className="timeline-label">{month === 1 ? shortMonthLabel(m) : shortMonthLabel(m).split('/')[0]}</span>
            </button>
          );
        })}
      </div>
      <button className="timeline-arrow" aria-label="Próximo mês" onClick={() => onSelect(addMonths(selected, 1))}>
        <Icon name="chevronRight" />
      </button>
    </div>
  );
}

function HeroTile({ statement, filtered }: { statement: Statement; filtered: boolean }) {
  const total = useCountUp(statement.total);
  return (
    <section className="tile tile-hero" style={{ ['--i' as string]: 0 }} aria-label="Total da fatura">
      <div className="hero-text">
        <span className="kicker on-ink">{filtered ? statement.card?.nickname : 'Todos os cartões'}</span>
        <p className="hero-total" aria-live="polite">
          {formatMoney(total)}
        </p>
        {statement.dueDate ? (
          <p className="hero-meta">
            <Icon name="calendar" size={16} /> Vence {formatDate(statement.dueDate)} · fecha {formatDate(statement.closingDate!)}
          </p>
        ) : (
          <p className="hero-meta">
            {statement.items.length} {statement.items.length === 1 ? 'lançamento' : 'lançamentos'} em {statement.people.length}{' '}
            {statement.people.length === 1 ? 'pessoa' : 'pessoas'}
          </p>
        )}
        <div className="hero-actions">
          {statement.total > 0 && <ShareButton statement={statement} />}
          <a
            className="btn btn-sm btn-on-ink"
            href={statementsApi.reportUrl(statement.month, statement.card?.id)}
            download
            aria-label={`Baixar o acerto de ${monthLabel(statement.month).toLowerCase()} em PDF`}
          >
            <Icon name="download" size={18} /> PDF
          </a>
        </div>
      </div>
      <Donut people={statement.people} total={statement.total} />
    </section>
  );
}

/** Anel com uma fatia por pessoa (proporcional ao que cada uma deve). */
function Donut({ people, total }: { people: PersonTotal[]; total: number }) {
  const r = 42;
  const c = 2 * Math.PI * r;
  let offset = 0;
  return (
    <svg className="donut" viewBox="0 0 100 100" role="img" aria-label="Divisão da fatura por pessoa">
      <circle cx="50" cy="50" r={r} className="donut-track" />
      {total > 0 &&
        people.map((p) => {
          const len = (p.total / total) * c;
          const gap = people.length > 1 ? Math.min(2, len / 3) : 0;
          const slice = (
            <circle
              key={p.personId}
              cx="50"
              cy="50"
              r={r}
              className="donut-slice"
              stroke={personColor(p.personId, p.owner)}
              strokeDasharray={`${Math.max(0, len - gap)} ${c}`}
              strokeDashoffset={-offset}
            />
          );
          offset += len;
          return slice;
        })}
      <text x="50" y="47" className="donut-count">
        {people.length}
      </text>
      <text x="50" y="61" className="donut-caption">
        {people.length === 1 ? 'pessoa' : 'pessoas'}
      </text>
    </svg>
  );
}

/** Pessoas do acerto. No computador, de 4 em 4 com troca de página; no celular, todas em lista. */
function PeoplePanel({
  statement,
  cardId,
  personFilter,
  onToggle,
}: {
  statement: Statement;
  cardId: number | null;
  personFilter: number | null;
  onToggle: (personId: number) => void;
}) {
  const paged = useMediaQuery('(min-width: 720px)');
  const people = statement.people;
  const pages = paged ? Math.max(1, Math.ceil(people.length / PEOPLE_PER_PAGE)) : 1;
  const [page, setPage] = useState(0);
  const current = Math.min(page, pages - 1);
  const visible = paged ? people.slice(current * PEOPLE_PER_PAGE, (current + 1) * PEOPLE_PER_PAGE) : people;

  if (people.length === 0) {
    return (
      <div className="people-panel">
        <div className="tile tile-empty" style={{ ['--i' as string]: 1 }}>
          <Icon name="receipt" size={28} />
          <p>Nenhuma compra cai nesta fatura.</p>
          <Link to={'/nova-compra' + (cardId ? `?cartao=${cardId}` : '')} className="btn btn-ink btn-sm">
            <Icon name="plus" size={16} /> Registrar compra
          </Link>
        </div>
      </div>
    );
  }

  return (
    <section className={pages > 1 ? 'people-panel has-pages' : 'people-panel'} aria-label="Quanto cada pessoa deve">
      <div className="people-page" key={current}>
        {visible.map((p, i) => (
          <PersonTile
            key={p.personId}
            person={p}
            index={i}
            total={statement.total}
            count={statement.items.filter((it) => it.shares.some((s) => s.personId === p.personId)).length}
            active={personFilter === p.personId}
            onToggle={() => onToggle(p.personId)}
          />
        ))}
      </div>
      {pages > 1 && (
        <nav className="people-pager" aria-label="Páginas de pessoas">
          <button
            type="button"
            className="icon-btn"
            aria-label="Pessoas anteriores"
            disabled={current === 0}
            onClick={() => setPage(current - 1)}
          >
            <Icon name="chevronLeft" size={18} />
          </button>
          <span className="people-pager-dots">
            {Array.from({ length: pages }, (_, n) => (
              <button
                key={n}
                type="button"
                aria-label={`Página ${n + 1} de ${pages}`}
                aria-current={n === current ? 'page' : undefined}
                onClick={() => setPage(n)}
              />
            ))}
          </span>
          <span className="people-pager-label" aria-live="polite">
            {current * PEOPLE_PER_PAGE + 1}–{current * PEOPLE_PER_PAGE + visible.length} de {people.length} pessoas
          </span>
          <button
            type="button"
            className="icon-btn"
            aria-label="Próximas pessoas"
            disabled={current === pages - 1}
            onClick={() => setPage(current + 1)}
          >
            <Icon name="chevronRight" size={18} />
          </button>
        </nav>
      )}
    </section>
  );
}

function PersonTile({
  person,
  index,
  total,
  count,
  active,
  onToggle,
}: {
  person: PersonTotal;
  index: number;
  total: number;
  count: number;
  active: boolean;
  onToggle: () => void;
}) {
  const amount = useCountUp(person.total);
  const share = total > 0 ? Math.round((person.total / total) * 100) : 0;
  return (
    <button
      className="tile tile-person"
      style={{ background: personColor(person.personId, person.owner), ['--i' as string]: index + 1 }}
      aria-pressed={active}
      onClick={onToggle}
      title={active ? 'Mostrar todas as compras' : `Mostrar só as compras de ${person.name}`}
    >
      <span className="tile-person-top">
        <span className="tile-person-name">{person.owner ? 'Você' : person.name}</span>
        <span className="tile-share">{share}%</span>
      </span>
      <strong className="tile-person-amount">{formatMoney(amount)}</strong>
      <span className="tile-person-meta">
        {count} {count === 1 ? 'lançamento' : 'lançamentos'}
        {active && (
          <span className="tile-check">
            <Icon name="check" size={14} /> filtrando
          </span>
        )}
      </span>
    </button>
  );
}

function Extrato({
  statement,
  personFilter,
  showCard,
  onClear,
}: {
  statement: Statement;
  personFilter: number | null;
  showCard: boolean;
  onClear: () => void;
}) {
  const items = statement.items.filter((i) => personFilter === null || i.shares.some((s) => s.personId === personFilter));
  const filteredName = statement.people.find((p) => p.personId === personFilter)?.name;

  return (
    <section className="extrato" aria-label="Compras da fatura">
      <div className="section-head">
        <h2>{filteredName ? `Compras de ${filteredName}` : 'Extrato'}</h2>
        {personFilter !== null && (
          <button className="link-btn" onClick={onClear}>
            Ver todas
          </button>
        )}
      </div>
      <ul className="extrato-list">
        {items.map((item, i) => {
          const shared = item.shares.length > 1;
          // filtrando por uma pessoa, o valor da linha é a parte dela
          const mine = personFilter === null ? undefined : item.shares.find((s) => s.personId === personFilter);
          return (
            <li
              key={item.recurringId ? `r${item.recurringId}` : `${item.purchaseId}-${item.installmentNumber}`}
              style={{ ['--i' as string]: i }}
            >
              <Link
                to={item.recurringId ? `/recorrentes/${item.recurringId}` : `/compras/${item.purchaseId}`}
                className="extrato-row"
              >
                <AvatarStack people={item.shares.map((s) => ({ id: s.personId, name: s.name, owner: s.owner }))} size={40} />
                <span className="extrato-main">
                  <span className="extrato-desc">{item.description}</span>
                  <span className="extrato-meta">
                    {formatShortDate(item.purchaseDate)}
                    {showCard && <> · {item.card.nickname}</>}
                    {shared && <span className="split-names" title={joinNames(item.shares)}>dividida: {joinNames(item.shares)}</span>}
                    {item.hasReceipt && (
                      <span className="has-receipt" title="Tem comprovante">
                        <Icon name="clip" size={14} />
                        <span className="visually-hidden">com comprovante</span>
                      </span>
                    )}
                    {item.recurringId ? (
                      <span className="pill pill-icon" title="Cobrança recorrente">
                        <Icon name="repeat" size={12} />
                        {item.installmentCount === 0 ? 'mensal' : `${item.installmentNumber} de ${item.installmentCount}`}
                      </span>
                    ) : item.installmentCount > 1 && (
                      <span className="pill">
                        {item.installmentNumber} de {item.installmentCount}
                      </span>
                    )}
                  </span>
                </span>
                <span className="extrato-amount">
                  {formatMoney(mine && shared ? mine.amount : item.amount)}
                  {mine && shared && <small>de {formatMoney(item.amount)}</small>}
                </span>
              </Link>
            </li>
          );
        })}
      </ul>
    </section>
  );
}

/** Copia (ou abre o compartilhar do celular) um resumo para mandar no grupo da família. */
function ShareButton({ statement }: { statement: Statement }) {
  const [done, setDone] = useState(false);
  const text = [
    `Acerto de ${shortMonthLabel(statement.month)}${statement.card ? ` (${statement.card.nickname})` : ''}`,
    ...statement.people.map((p) => `• ${p.name}: ${formatMoney(p.total)}`),
    `Total: ${formatMoney(statement.total)}`,
  ].join('\n');

  async function share() {
    try {
      if (navigator.share && matchMedia('(pointer: coarse)').matches) {
        await navigator.share({ text });
        return;
      }
      await navigator.clipboard.writeText(text);
      setDone(true);
      setTimeout(() => setDone(false), 2500);
    } catch {
      // compartilhamento cancelado: nada a fazer
    }
  }

  return (
    <Button variant="lime" icon={done ? 'check' : 'share'} onClick={share} className="btn-sm">
      <span aria-live="polite">{done ? 'Resumo copiado' : 'Enviar acerto'}</span>
    </Button>
  );
}

function PageSpinner() {
  return (
    <div className="page-spinner">
      <Spinner />
    </div>
  );
}

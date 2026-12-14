import { useEffect, useState, type FormEvent } from 'react';
import { useLocation, useSearchParams } from 'react-router-dom';
import { ApiError, errorMessage } from '../api/client';
import { cardsApi } from '../api/endpoints';
import { BRAND_LABEL, CARD_BRANDS, type Card, type CardBrand, type CardInput } from '../api/types';
import { Alert, Button, ConfirmDialog, EmptyState, ErrorState, Field, IconButton, Modal, Pagination, Spinner, usePages } from '../components/ui';
import { statementMonthFor } from '../lib/billing';
import { monthLabel, todayIso } from '../lib/months';
import { CARD_MAX, cardNicknameProblem } from '../lib/names';
import { useLoad } from '../lib/useLoad';

const DAYS = Array.from({ length: 31 }, (_, i) => i + 1);

/** Cartões por página: 3 linhas de 3 no computador. */
const CARDS_PER_PAGE = 9;

export function CardsPage() {
  const [params, setParams] = useSearchParams();
  const welcome = (useLocation().state as { welcome?: boolean } | null)?.welcome;
  const cards = useLoad(() => cardsApi.list(), []);
  const [editing, setEditing] = useState<Card | 'new' | null>(params.get('novo') ? 'new' : null);
  const [removing, setRemoving] = useState<Card | null>(null);
  const list = cards.data ?? [];
  const paged = usePages(list, CARDS_PER_PAGE);
  // depois de salvar, abre a página em que o cartão ficou na ordem alfabética
  const [justSaved, setJustSaved] = useState<number | null>(null);
  useEffect(() => {
    if (justSaved === null) return;
    const index = list.findIndex((c) => c.id === justSaved);
    if (index >= 0) {
      paged.showIndex(index);
      setJustSaved(null);
    }
  }, [list, justSaved, paged]);

  function closeForm() {
    setEditing(null);
    if (params.get('novo')) setParams({}, { replace: true });
  }

  return (
    <div className="page">
      <div className="page-head">
        <div>
          <span className="kicker">Sua carteira</span>
          <h1 className="display">Cartões</h1>
        </div>
        <Button variant="ink" icon="plus" onClick={() => setEditing('new')}>
          Novo cartão
        </Button>
      </div>
      {welcome && <Alert tone="success">Conta criada! Agora cadastre o cartão que você costuma emprestar.</Alert>}

      {cards.error ? (
        <ErrorState error={cards.error} onRetry={cards.reload} />
      ) : !cards.data ? (
        <div className="page-spinner">
          <Spinner />
        </div>
      ) : cards.data.length === 0 ? (
        <EmptyState icon="card" title="Nenhum cartão ainda">
          <p>Cadastre os cartões que você empresta para a família.</p>
        </EmptyState>
      ) : (
        <>
          <ul className="wallet">
            {paged.visible.map((c, i) => (
              <CreditCard key={c.id} card={c} index={i} onEdit={() => setEditing(c)} onRemove={() => setRemoving(c)} />
            ))}
          </ul>
          <Pagination
            page={paged.page}
            pages={paged.pages}
            onChange={paged.setPage}
            label="Páginas de cartões"
            summary={`${paged.from}–${paged.to} de ${cards.data.length} cartões`}
          />
        </>
      )}

      <Modal open={editing !== null} title={editing === 'new' ? 'Novo cartão' : 'Editar cartão'} onClose={closeForm}>
        {editing !== null && (
          <CardForm
            card={editing === 'new' ? undefined : editing}
            onSaved={(saved) => {
              closeForm();
              setJustSaved(saved.id);
              cards.reload();
            }}
          />
        )}
      </Modal>

      <ConfirmDialog
        open={removing !== null}
        title="Excluir cartão?"
        message={<>O cartão "{removing?.nickname}" será removido. Só é possível excluir cartões sem compras registradas.</>}
        confirmLabel="Excluir"
        onClose={() => setRemoving(null)}
        onConfirm={async () => {
          await cardsApi.remove(removing!.id);
          cards.reload();
        }}
      />
    </div>
  );
}

function CardForm({ card, onSaved }: { card?: Card; onSaved: (saved: Card) => void }) {
  const [form, setForm] = useState<CardInput>(
    card ?? { nickname: '', brand: 'MASTERCARD', closingDay: 1, dueDay: 10 },
  );
  const [error, setError] = useState<unknown>();
  const [nicknameError, setNicknameError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const apiError = error instanceof ApiError ? error : undefined;
  const set = <K extends keyof CardInput>(key: K, value: CardInput[K]) => setForm((f) => ({ ...f, [key]: value }));

  async function submit(e: FormEvent) {
    e.preventDefault();
    const problem = cardNicknameProblem(form.nickname);
    setNicknameError(problem);
    if (problem) return;
    setBusy(true);
    setError(undefined);
    try {
      onSaved(card ? await cardsApi.update(card.id, form) : await cardsApi.create(form));
    } catch (err) {
      setError(err);
      setBusy(false);
    }
  }

  return (
    <form className="stack" onSubmit={submit} noValidate>
      {error !== undefined && apiError?.code !== 'VALIDATION_ERROR' && <Alert>{errorMessage(error)}</Alert>}
      <Field label="Apelido" error={nicknameError ?? apiError?.fieldError('nickname')} hint="Como você chama o cartão. Ex.: Nubank, Itaú da mãe.">
        {(p) => <input {...p} required autoFocus maxLength={CARD_MAX} value={form.nickname} onChange={(e) => { set('nickname', e.target.value); setNicknameError(undefined); }} />}
      </Field>
      <Field label="Bandeira">
        {(p) => (
          <select {...p} value={form.brand} onChange={(e) => set('brand', e.target.value as CardBrand)}>
            {CARD_BRANDS.map((b) => (
              <option key={b} value={b}>
                {BRAND_LABEL[b]}
              </option>
            ))}
          </select>
        )}
      </Field>
      <div className="grid-2">
        <Field label="Dia do fechamento" error={apiError?.fieldError('closingDay')}>
          {(p) => (
            <select {...p} value={form.closingDay} onChange={(e) => set('closingDay', Number(e.target.value))}>
              {DAYS.map((d) => (
                <option key={d}>{d}</option>
              ))}
            </select>
          )}
        </Field>
        <Field label="Dia do vencimento" error={apiError?.fieldError('dueDay')}>
          {(p) => (
            <select {...p} value={form.dueDay} onChange={(e) => set('dueDay', Number(e.target.value))}>
              {DAYS.map((d) => (
                <option key={d}>{d}</option>
              ))}
            </select>
          )}
        </Field>
      </div>
      <p className="muted small">
        Compras feitas a partir do dia do fechamento vão para a fatura seguinte. Os dois dias aparecem no app do banco.
        {card && ' Mudar os dias vale só para as próximas compras.'}
      </p>
      <div className="row-end">
        <Button type="submit" busy={busy} disabled={!form.nickname.trim()}>
          {card ? 'Salvar' : 'Cadastrar cartão'}
        </Button>
      </div>
    </form>
  );
}

/** Dias até o próximo fechamento e quanto do ciclo atual já passou (para a barrinha do cartão). */
function cycle(closingDay: number, today = new Date()) {
  const clamp = (y: number, m: number) => new Date(y, m, Math.min(closingDay, new Date(y, m + 1, 0).getDate()));
  const y = today.getFullYear();
  const m = today.getMonth();
  const start = new Date(y, m, today.getDate());
  let next = clamp(y, m);
  if (next <= start) next = clamp(y, m + 1);
  const prev = clamp(next.getFullYear(), next.getMonth() - 1);
  const day = 86_400_000;
  const daysLeft = Math.round((next.getTime() - start.getTime()) / day);
  const length = Math.round((next.getTime() - prev.getTime()) / day);
  return { daysLeft, progress: Math.min(1, Math.max(0, 1 - daysLeft / length)) };
}

function CreditCard({ card, index, onEdit, onRemove }: { card: Card; index: number; onEdit: () => void; onRemove: () => void }) {
  const { daysLeft, progress } = cycle(card.closingDay);
  const goesTo = statementMonthFor(todayIso(), card.closingDay, card.dueDay);
  return (
    <li className="wallet-item" style={{ ['--i' as string]: index }}>
      <div className={`credit-card credit-card-${index % 4}`}>
        <div className="credit-card-top">
          <span className="credit-card-chip" aria-hidden="true" />
          <span className="credit-card-actions">
            <IconButton icon="edit" label={`Editar ${card.nickname}`} onClick={onEdit} />
            <IconButton icon="trash" label={`Excluir ${card.nickname}`} onClick={onRemove} />
          </span>
        </div>
        <span className="credit-card-name">{card.nickname}</span>
        <span className="credit-card-bottom">
          <span>Fecha dia {card.closingDay}</span>
          <span>Vence dia {card.dueDay}</span>
          <strong>{BRAND_LABEL[card.brand]}</strong>
        </span>
      </div>
      <div className="cycle">
        <div className="cycle-row">
          <span>{daysLeft === 0 ? 'Fecha hoje' : daysLeft === 1 ? 'Fecha amanhã' : `Fecha em ${daysLeft} dias`}</span>
          <span className="muted">Compra hoje cai em {monthLabel(goesTo, true).toLowerCase()}</span>
        </div>
        <div className="progress" aria-hidden="true">
          <span style={{ width: `${progress * 100}%` }} />
        </div>
      </div>
    </li>
  );
}

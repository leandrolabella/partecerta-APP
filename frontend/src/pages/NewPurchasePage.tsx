import { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { ApiError, errorMessage } from '../api/client';
import { cardsApi, peopleApi, purchasesApi, recurringApi } from '../api/endpoints';
import { BRAND_LABEL, type Card, type Person, type Purchase, type Recurring } from '../api/types';
import { Icon } from '../components/Icon';
import { ReceiptPicker } from '../components/ReceiptPicker';
import { Alert, Avatar, AvatarStack, Button, EmptyState, ErrorState, Field, MoneyInput, SearchInput, Spinner } from '../components/ui';
import { joinNames, searchKey, splitInstallments, splitShares, statementMonthFor } from '../lib/billing';
import { personColor } from '../lib/colors';
import { formatMoney } from '../lib/money';
import { addMonths, currentMonth, monthLabel, shortMonthLabel, todayIso } from '../lib/months';
import { useLoad } from '../lib/useLoad';

const LAST_CARD_KEY = 'partecerta:lastCardId';
const MAX_INSTALLMENTS = 24;
const PREVIEW_BARS = 12;
const MAX_CHARGES_SLIDER = 60;

type Kind = 'compra' | 'recorrente';

/** A partir de quantas pessoas (ou cartões) aparece o campo de busca. */
const SEARCH_FROM = 8;

export function NewPurchasePage() {
  const data = useLoad(() => Promise.all([cardsApi.list(), peopleApi.list()]), []);

  if (data.error) return <ErrorState error={data.error} onRetry={data.reload} />;
  if (!data.data)
    return (
      <div className="page-spinner">
        <Spinner />
      </div>
    );

  const [cards, people] = data.data;
  if (cards.length === 0) {
    return (
      <div className="page">
        <EmptyState icon="card" title="Cadastre um cartão primeiro">
          <p>Para registrar uma compra, o Parte Certa precisa saber em qual cartão ela foi feita.</p>
          <Link to="/cartoes?novo=1" className="btn btn-ink">
            Cadastrar cartão
          </Link>
        </EmptyState>
      </div>
    );
  }
  return <PurchaseForm cards={cards} people={people} />;
}

/** Edição: o mesmo formulário da nova compra, já preenchido. */
export function EditPurchasePage() {
  const id = Number(useParams().id);
  const data = useLoad(() => Promise.all([purchasesApi.get(id), cardsApi.list(), peopleApi.list()]), [id]);

  if (data.error) return <ErrorState error={data.error} onRetry={data.reload} />;
  if (!data.data)
    return (
      <div className="page-spinner">
        <Spinner />
      </div>
    );
  const [purchase, cards, people] = data.data;
  return <PurchaseForm cards={cards} people={people} editing={purchase} />;
}

/**
 * Formulário de compra e de cobrança recorrente (assinatura ou mensalidade). Na criação dá para alternar entre os
 * dois; na edição, o tipo fica fixo.
 */
export function PurchaseForm({
  cards,
  people,
  editing,
  editingRecurring,
}: {
  cards: Card[];
  people: Person[];
  editing?: Purchase;
  editingRecurring?: Recurring;
}) {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const owner = people.find((p) => p.owner)!;
  const source = editing ?? editingRecurring;

  const [kind, setKind] = useState<Kind>(
    editingRecurring || (!editing && params.get('tipo') === 'recorrente') ? 'recorrente' : 'compra',
  );
  const recurring = kind === 'recorrente';
  const [cardId, setCardId] = useState<number>(() => source?.cardId ?? initialCard(cards, params.get('cartao')));
  const [personIds, setPersonIds] = useState<number[]>(source?.people.map((p) => p.id) ?? [owner.id]);
  const [personQuery, setPersonQuery] = useState('');
  const [cardQuery, setCardQuery] = useState('');
  // na busca, quem já está marcado continua à vista, para dar para desmarcar
  const personKey = searchKey(personQuery);
  const shownPeople = personKey
    ? people.filter((p) => personIds.includes(p.id) || searchKey(p.owner ? 'Você' : p.name).includes(personKey))
    : people;
  const cardKey = searchKey(cardQuery);
  const shownCards = cards
    .map((c, i) => ({ c, i }))
    .filter(({ c }) => !cardKey || c.id === cardId || searchKey(c.nickname).includes(cardKey));
  const [description, setDescription] = useState(source?.description ?? '');
  const [cents, setCents] = useState(() =>
    editing ? Math.round(editing.totalAmount * 100) : editingRecurring ? Math.round(priceNow(editingRecurring) * 100) : 0,
  );
  const [installments, setInstallments] = useState(editing?.installmentCount ?? 1);
  const [hasTerm, setHasTerm] = useState(editingRecurring ? editingRecurring.chargeCount !== null : false);
  const [chargeCount, setChargeCount] = useState(editingRecurring?.chargeCount ?? 12);
  const [date, setDate] = useState(editing?.purchaseDate ?? editingRecurring?.startDate ?? todayIso());
  const [receiptFile, setReceiptFile] = useState<File | null>(null);
  const [receiptRemoved, setReceiptRemoved] = useState(false);
  const [receiptError, setReceiptError] = useState<string>();
  const [error, setError] = useState<unknown>();
  const [busy, setBusy] = useState(false);
  const existingReceipt = editing && !receiptRemoved ? editing.receipt : null;

  useEffect(() => {
    if (!source) localStorage.setItem(LAST_CARD_KEY, String(cardId));
  }, [cardId, source]);
  const backTo = editing ? `/compras/${editing.id}` : editingRecurring ? `/recorrentes/${editingRecurring.id}` : '/';
  const maxInstallments = Math.max(MAX_INSTALLMENTS, editing?.installmentCount ?? 0);
  const maxCharges = Math.max(MAX_CHARGES_SLIDER, editingRecurring?.chargeCount ?? 0);
  // quantas vezes o valor entra na fatura: parcelas da compra ou cobranças da recorrente (sem prazo: 12 na prévia)
  const times = recurring ? (hasTerm ? chargeCount : PREVIEW_BARS) : installments;

  const card = cards.find((c) => c.id === cardId)!;
  // mesma ordem do backend: a lista de pessoas já vem com o dono primeiro e depois por nome
  const chosen = people.filter((p) => personIds.includes(p.id));
  const shared = chosen.length > 1;
  const apiError = error instanceof ApiError ? error : undefined;
  const firstMonth = date ? statementMonthFor(date, card.closingDay, card.dueDay) : null;
  const parts = recurring ? Array(times).fill(cents) : splitInstallments(Math.max(cents, installments), installments);
  const tooSmall = cents > 0 && cents < (recurring ? 1 : installments) * chosen.length;
  // parte de cada pessoa no total, ou no valor do mês na recorrente (os centavos que sobram ficam com a primeira)
  const shares = splitShares(Math.max(cents, chosen.length), chosen.length);
  const ready = description.trim() !== '' && cents > 0 && !tooSmall && !!date;

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(undefined);
    try {
      if (recurring) {
        await submitRecurring();
        return;
      }
      const input = {
        personIds,
        description,
        totalAmount: cents / 100,
        installmentCount: installments,
        purchaseDate: date,
      };
      const purchase = editing
        ? await purchasesApi.update(editing.id, { ...input, cardId })
        : await purchasesApi.create(cardId, input);

      // o comprovante vai depois: se falhar, a compra já está salva e a pessoa tenta de novo na edição
      try {
        if (receiptFile) await purchasesApi.uploadReceipt(purchase.id, receiptFile);
        else if (editing?.receipt && receiptRemoved) await purchasesApi.removeReceipt(purchase.id);
      } catch (err) {
        navigate(`/compras/${purchase.id}`, {
          replace: !!editing,
          state: { flash: `A compra foi salva, mas o comprovante não: ${errorMessage(err)}`, flashTone: 'error' },
        });
        return;
      }

      if (editing) {
        navigate(backTo, { replace: true, state: { flash: `"${purchase.description}" foi atualizada.` } });
        return;
      }
      const first = purchase.installments[0].statementMonth;
      navigate(`/?mes=${first}&cartao=${cardId}`, {
        state: { flash: `"${purchase.description}" entrou no acerto de ${monthLabel(first).toLowerCase()}.` },
      });
    } catch (err) {
      setError(err);
      setBusy(false);
    }
  }

  async function submitRecurring() {
    const input = { personIds, description, startDate: date, chargeCount: hasTerm ? chargeCount : null };
    if (editingRecurring) {
      const saved = await recurringApi.update(editingRecurring.id, { ...input, cardId });
      navigate(backTo, { replace: true, state: { flash: `"${saved.description}" foi atualizada.` } });
      return;
    }
    const saved = await recurringApi.create(cardId, { ...input, amount: cents / 100 });
    const from = monthLabel(saved.firstMonth).toLowerCase();
    navigate(`/?mes=${saved.firstMonth}&cartao=${cardId}`, {
      state: {
        flash: saved.chargeCount
          ? `"${saved.description}" entra em ${saved.chargeCount} acertos, a partir de ${from}.`
          : `"${saved.description}" entra todo mês, a partir do acerto de ${from}.`,
      },
    });
  }

  const title = editingRecurring ? 'Editar recorrente' : editing ? 'Editar compra' : recurring ? 'Nova recorrente' : 'Nova compra';

  return (
    <form className="compose" onSubmit={submit} noValidate>
      <div className="compose-main">
        <div className="compose-head">
          <span className="kicker">{title}</span>
          <Link to={backTo} className="icon-btn" aria-label="Cancelar e voltar">
            <Icon name="close" />
          </Link>
        </div>

        {!source && (
          <div className="segmented" role="group" aria-label="Tipo de lançamento">
            <button type="button" aria-pressed={!recurring} onClick={() => setKind('compra')}>
              <Icon name="receipt" size={18} /> Compra
            </button>
            <button type="button" aria-pressed={recurring} onClick={() => setKind('recorrente')}>
              <Icon name="repeat" size={18} /> Recorrente
            </button>
          </div>
        )}

        {error !== undefined && apiError?.code !== 'VALIDATION_ERROR' && <Alert>{errorMessage(error)}</Alert>}

        {editingRecurring ? (
          <div className="field">
            <span className="field-label">Valor por mês</span>
            <p className="recurring-amount">{formatMoney(cents / 100)}</p>
            <p className="field-msg">
              Para reajustar, use “Mudar valor” na página da cobrança. Assim os acertos anteriores continuam com o valor antigo.
            </p>
          </div>
        ) : (
          <Field
            label={recurring ? 'Quanto por mês?' : 'Quanto foi?'}
            error={apiError?.fieldError(recurring ? 'amount' : 'totalAmount') ?? (tooSmall
                ? shared || recurring
                  ? 'Valor pequeno demais para dividir assim.'
                  : 'Valor pequeno demais para tantas parcelas.'
                : undefined)}
          >
            {(p) => <MoneyInput {...p} hero cents={cents} onChange={setCents} />}
          </Field>
        )}

        <fieldset className="field">
          <legend>Quem comprou?</legend>
          <p className="field-msg who-hint">
            {shared
              ? `Dividindo em partes iguais entre ${chosen.length} pessoas.`
              : `Marque mais de uma pessoa para dividir ${recurring ? 'a cobrança' : 'a compra'}.`}
          </p>
          {people.length > SEARCH_FROM && (
            <SearchInput label="Buscar pessoa" placeholder={`Buscar entre ${people.length} pessoas`} value={personQuery} onChange={setPersonQuery} />
          )}
          <div className="who">
            {personKey && shownPeople.every((p) => personIds.includes(p.id)) && <p className="field-msg who-none">Ninguém com esse nome.</p>}
            {shownPeople.map((p) => (
              <button
                key={p.id}
                type="button"
                className="who-option"
                aria-pressed={personIds.includes(p.id)}
                onClick={() => setPersonIds((ids) => togglePerson(ids, p.id))}
              >
                <Avatar name={p.owner ? 'Você' : p.name} color={personColor(p.id, p.owner)} size={52} />
                <span className="who-name" title={p.owner ? undefined : p.name}>{p.owner ? 'Você' : p.name}</span>
              </button>
            ))}
            <Link to="/pessoas" className="who-option who-add">
              <span className="who-add-circle">
                <Icon name="plus" />
              </span>
              <span>Pessoa</span>
            </Link>
          </div>
        </fieldset>

        <fieldset className="field">
          <legend>Em qual cartão?</legend>
          {cards.length > SEARCH_FROM && (
            <SearchInput label="Buscar cartão" placeholder={`Buscar entre ${cards.length} cartões`} value={cardQuery} onChange={setCardQuery} />
          )}
          <div className="card-picker">
            {cardKey && shownCards.every(({ c }) => c.id === cardId) && <p className="field-msg who-none">Nenhum cartão com esse nome.</p>}
            {shownCards.map(({ c, i }) => (
              <button
                key={c.id}
                type="button"
                className={`mini-card mini-card-${i % 4}`}
                aria-pressed={cardId === c.id}
                onClick={() => setCardId(c.id)}
              >
                <span className="mini-card-brand">{BRAND_LABEL[c.brand]}</span>
                <span className="mini-card-name">{c.nickname}</span>
                {cardId === c.id && (
                  <span className="mini-card-check">
                    <Icon name="check" size={14} />
                  </span>
                )}
              </button>
            ))}
          </div>
        </fieldset>

        <div className="grid-2">
          <Field label="O que foi?" error={apiError?.fieldError('description')}>
            {(p) => (
              <input
                {...p}
                required
                maxLength={200}
                placeholder={recurring ? 'Spotify, curso de inglês...' : 'Geladeira, mercado...'}
                value={description}
                onChange={(e) => setDescription(e.target.value)}
              />
            )}
          </Field>
          <Field
            label={recurring ? 'Primeira cobrança' : 'Quando?'}
            error={apiError?.fieldError(recurring ? 'startDate' : 'purchaseDate')}
          >
            {(p) => <input {...p} type="date" required value={date} onChange={(e) => setDate(e.target.value)} />}
          </Field>
        </div>

        {recurring ? (
          <fieldset className="field">
            <legend>Até quando?</legend>
            <div className="segmented segmented-sm" role="group" aria-label="Prazo">
              <button type="button" aria-pressed={!hasTerm} onClick={() => setHasTerm(false)}>
                Sem prazo
              </button>
              <button type="button" aria-pressed={hasTerm} onClick={() => setHasTerm(true)}>
                Com prazo
              </button>
            </div>
            {hasTerm ? (
              <div className="installments-control">
                <input
                  type="range"
                  min={2}
                  max={maxCharges}
                  value={chargeCount}
                  aria-label="Quantidade de cobranças"
                  onChange={(e) => setChargeCount(Number(e.target.value))}
                  aria-valuetext={`${chargeCount} cobranças`}
                  style={{ ['--fill' as string]: `${((chargeCount - 2) / (maxCharges - 2)) * 100}%` }}
                />
                <span className="installments-value">{chargeCount}x</span>
              </div>
            ) : null}
            <p className="field-msg">
              {hasTerm
                ? 'Ex.: a mensalidade de um curso. Para sozinha depois da última cobrança.'
                : 'Ex.: uma assinatura. Entra em todo acerto até você encerrar.'}
            </p>
            {apiError?.fieldError('chargeCount') && <p className="field-msg error">{apiError.fieldError('chargeCount')}</p>}
          </fieldset>
        ) : (
          <Field label="Parcelas" error={apiError?.fieldError('installmentCount')}>
            {(p) => (
              <div className="installments-control">
                <input
                  {...p}
                  type="range"
                  min={1}
                  max={maxInstallments}
                  value={installments}
                  onChange={(e) => setInstallments(Number(e.target.value))}
                  aria-valuetext={installments === 1 ? 'À vista' : `${installments} parcelas`}
                  style={{ ['--fill' as string]: `${((installments - 1) / (maxInstallments - 1)) * 100}%` }}
                />
                <span className="installments-value">{installments === 1 ? 'à vista' : `${installments}x`}</span>
              </div>
            )}
          </Field>
        )}

        {!recurring && (
        <ReceiptPicker
          file={receiptFile}
          existing={existingReceipt}
          existingUrl={editing ? purchasesApi.receiptUrl(editing.id) : undefined}
          error={receiptError}
          onPick={(file, problem) => {
            setReceiptFile(file);
            setReceiptError(problem);
          }}
          onRemoveExisting={() => setReceiptRemoved(true)}
        />
        )}
      </div>

      <aside className="compose-preview" aria-live="polite">
        <div className="receipt">
          <span className="kicker">Como fica</span>
          <div className="receipt-who">
            <AvatarStack people={chosen} size={44} />
            <div>
              <strong>{description.trim() || (recurring ? 'Nova recorrente' : 'Nova compra')}</strong>
              <small>
                {joinNames(chosen)} · {card.nickname}
              </small>
            </div>
          </div>
          <p className="receipt-total">
            {formatMoney(cents / 100)}
            {recurring && <small>/mês</small>}
          </p>
          {shared && cents > 0 && !tooSmall && (
            <ul className="receipt-split">
              {chosen.map((p, i) => (
                <li key={p.id}>
                  <span className="receipt-split-dot" style={{ background: personColor(p.id, p.owner) }} />
                  {p.owner ? 'Você' : p.name}
                  <strong>{formatMoney(shares[i] / 100)}</strong>
                </li>
              ))}
            </ul>
          )}
          {firstMonth && cents > 0 && !tooSmall ? (
            <>
              <p className="receipt-line">
                {recurring ? (
                  hasTerm ? (
                    <>
                      <strong>{chargeCount} cobranças</strong> de {formatMoney(cents / 100)}
                    </>
                  ) : (
                    <>
                      Todo mês, <strong>sem prazo</strong>
                    </>
                  )
                ) : installments === 1 ? (
                  <>
                    Entra no acerto de <strong>{monthLabel(firstMonth).toLowerCase()}</strong>
                  </>
                ) : (
                  <>
                    <strong>{installments}x</strong> de {formatMoney(parts[parts.length - 1] / 100)}
                    {parts[0] !== parts[parts.length - 1] && <> (1ª de {formatMoney(parts[0] / 100)})</>}
                  </>
                )}
              </p>
              <div className="receipt-bars" aria-hidden="true">
                {parts.slice(0, PREVIEW_BARS).map((_, i) => (
                  <span key={`${kind}-${times}-${i}`} style={{ ['--i' as string]: i }}>
                    <i />
                    <small>{shortMonthLabel(addMonths(firstMonth, i)).split('/')[0]}</small>
                  </span>
                ))}
                {times > PREVIEW_BARS && <em>+{times - PREVIEW_BARS}</em>}
                {recurring && !hasTerm && <em aria-hidden="true">…</em>}
              </div>
              {recurring && !hasTerm ? (
                <p className="receipt-note">A partir de {monthLabel(firstMonth).toLowerCase()}, até você encerrar.</p>
              ) : (
                times > 1 && (
                  <p className="receipt-note">
                    De {shortMonthLabel(firstMonth)} a {shortMonthLabel(addMonths(firstMonth, times - 1))}
                  </p>
                )
              )}
            </>
          ) : (
            <p className="receipt-note">
              Digite o valor para ver em quais faturas {recurring ? 'a cobrança' : 'a compra'} cai.
            </p>
          )}
          <p className="receipt-note">
            {card.nickname}: fecha dia {card.closingDay}, vence dia {card.dueDay}.
          </p>
          {!recurring && (receiptFile || existingReceipt) && (
            <p className="receipt-note receipt-attached">
              <Icon name="clip" size={16} /> {receiptFile?.name ?? existingReceipt?.fileName}
            </p>
          )}
        </div>
        <Button type="submit" variant="ink" busy={busy} className="btn-block btn-lg" disabled={!ready}>
          {source ? (
            'Salvar alterações'
          ) : recurring ? (
            <>Registrar {cents > 0 ? `${formatMoney(cents / 100)} por mês` : 'recorrente'}</>
          ) : (
            <>Registrar {cents > 0 ? formatMoney(cents / 100) : 'compra'}</>
          )}
        </Button>
      </aside>
    </form>
  );
}

/** Marca ou desmarca a pessoa. Sempre fica pelo menos uma: desmarcar a última não faz nada. */
function togglePerson(ids: number[], id: number): number[] {
  if (!ids.includes(id)) return [...ids, id];
  return ids.length === 1 ? ids : ids.filter((x) => x !== id);
}

/** Valor que vale no acerto deste mês (ou o primeiro, se a cobrança ainda não começou). */
export function priceNow(r: Recurring, month = currentMonth()): number {
  return [...r.prices].reverse().find((p) => p.fromMonth <= month)?.amount ?? r.prices[0].amount;
}

function initialCard(cards: Card[], fromUrl: string | null): number {
  const candidates = [Number(fromUrl), Number(localStorage.getItem(LAST_CARD_KEY))];
  return candidates.find((id) => cards.some((c) => c.id === id)) ?? cards[0].id;
}

import { useEffect, useState, type FormEvent } from 'react';
import { errorMessage } from '../api/client';
import { peopleApi } from '../api/endpoints';
import type { Person } from '../api/types';
import { Avatar, Button, ConfirmDialog, ErrorState, Field, IconButton, Modal, Pagination, Spinner, usePages } from '../components/ui';
import { personColor } from '../lib/colors';
import { PERSON_MAX, personNameProblem } from '../lib/names';
import { useLoad } from '../lib/useLoad';

/** Pessoas por página: 4 linhas de 3 no computador, 12 cartões no celular. */
const PEOPLE_PER_PAGE = 12;

export function PeoplePage() {
  const people = useLoad(() => peopleApi.list(), []);
  const [name, setName] = useState('');
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [renaming, setRenaming] = useState<Person | null>(null);
  const [removing, setRemoving] = useState<Person | null>(null);
  const list = people.data ?? [];
  const paged = usePages(list, PEOPLE_PER_PAGE);
  // depois de adicionar, abre a página em que a pessoa nova ficou na ordem alfabética
  const [justAdded, setJustAdded] = useState<number | null>(null);
  useEffect(() => {
    if (justAdded === null) return;
    const index = list.findIndex((p) => p.id === justAdded);
    if (index >= 0) {
      paged.showIndex(index);
      setJustAdded(null);
    }
  }, [list, justAdded, paged]);

  async function add(e: FormEvent) {
    e.preventDefault();
    const problem = personNameProblem(name);
    if (problem) return setError(problem);
    setBusy(true);
    setError(undefined);
    try {
      const created = await peopleApi.create(name);
      setName('');
      setJustAdded(created.id);
      people.reload();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="page narrow">
      <div>
        <span className="kicker">Quem usa seus cartões</span>
        <h1 className="display">Pessoas</h1>
      </div>

      <form className="add-person" onSubmit={add} noValidate>
        <Field label="Adicionar pessoa" error={error}>
          {(p) => (
            <input {...p} maxLength={PERSON_MAX} placeholder="Ex.: Mãe, João" value={name} onChange={(e) => { setName(e.target.value); setError(undefined); }} />
          )}
        </Field>
        <Button type="submit" variant="ink" icon="plus" busy={busy} disabled={!name.trim()}>
          Adicionar
        </Button>
      </form>

      {people.error ? (
        <ErrorState error={people.error} onRetry={people.reload} />
      ) : !people.data ? (
        <div className="page-spinner">
          <Spinner />
        </div>
      ) : (
        <>
        <ul className="people-grid">
          {paged.visible.map((p, i) => (
            <li key={p.id} className="person-card" style={{ background: personColor(p.id, p.owner), ['--i' as string]: i }}>
              <Avatar name={p.owner ? 'Você' : p.name} color="rgb(255 255 255 / 0.55)" size={48} />
              <span className="person-card-name">
                {p.name}
                <small>{p.owner ? 'Você, nas suas próprias compras' : 'Pega seu cartão emprestado'}</small>
              </span>
              {!p.owner && (
                <span className="person-card-actions">
                  <IconButton icon="edit" label={`Renomear ${p.name}`} onClick={() => setRenaming(p)} />
                  <IconButton icon="trash" label={`Remover ${p.name}`} onClick={() => setRemoving(p)} />
                </span>
              )}
            </li>
          ))}
        </ul>
        <Pagination
          page={paged.page}
          pages={paged.pages}
          onChange={paged.setPage}
          label="Páginas de pessoas"
          summary={`${paged.from}–${paged.to} de ${list.length} pessoas`}
        />
        </>
      )}

      <Modal open={renaming !== null} title="Renomear pessoa" onClose={() => setRenaming(null)}>
        {renaming && (
          <RenameForm
            person={renaming}
            onSaved={() => {
              setRenaming(null);
              people.reload();
            }}
          />
        )}
      </Modal>

      <ConfirmDialog
        open={removing !== null}
        title="Remover pessoa?"
        message={<>"{removing?.name}" sai da sua lista. Só é possível remover quem não tem compras registradas.</>}
        confirmLabel="Remover"
        onClose={() => setRemoving(null)}
        onConfirm={async () => {
          await peopleApi.remove(removing!.id);
          people.reload();
        }}
      />
    </div>
  );
}

function RenameForm({ person, onSaved }: { person: Person; onSaved: () => void }) {
  const [name, setName] = useState(person.name);
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    const problem = personNameProblem(name);
    if (problem) return setError(problem);
    setBusy(true);
    try {
      await peopleApi.rename(person.id, name);
      onSaved();
    } catch (err) {
      setError(errorMessage(err));
      setBusy(false);
    }
  }

  return (
    <form className="stack" onSubmit={submit} noValidate>
      <Field label="Nome" error={error}>
        {(p) => <input {...p} required maxLength={PERSON_MAX} value={name} onChange={(e) => setName(e.target.value)} autoFocus />}
      </Field>
      <div className="row-end">
        <Button type="submit" busy={busy} disabled={!name.trim()}>
          Salvar
        </Button>
      </div>
    </form>
  );
}

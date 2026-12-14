import { addMonths, toMonth } from './months';

// Mesma regra do backend (BillingCycle.java), usada só para PRÉ-VISUALIZAR em qual fatura a compra vai cair.
// Quem decide de verdade é o servidor.
//  - compras a partir do dia de fechamento vão para a fatura seguinte;
//  - se vence depois do dia de fechamento, vence no mesmo mês; senão, no mês seguinte;
//  - dias que não existem no mês viram o último dia do mês.

function daysInMonth(year: number, month: number): number {
  return new Date(year, month, 0).getDate();
}

export function statementMonthFor(purchaseDateIso: string, closingDay: number, dueDay: number): string {
  const [y, m, d] = purchaseDateIso.split('-').map(Number);
  const closingThisMonth = Math.min(closingDay, daysInMonth(y, m));
  let closingMonth = toMonth(y, m);
  if (d >= closingThisMonth) closingMonth = addMonths(closingMonth, 1);
  return dueDay > closingDay ? closingMonth : addMonths(closingMonth, 1);
}

/** "Você, Bia e Caio": nomes de quem divide uma compra. */
export function joinNames(people: { name: string; owner: boolean }[]): string {
  const names = people.map((p) => (p.owner ? 'Você' : p.name));
  // com muita gente, a lista inteira vira um bloco enorme: mostra 2 nomes e a contagem do resto
  if (names.length > 3) return `${names[0]}, ${names[1]} e mais ${names.length - 2} pessoas`;
  return names.length <= 1 ? (names[0] ?? '') : `${names.slice(0, -1).join(', ')} e ${names[names.length - 1]}`;
}

/** Texto sem acento e em minúsculas, para buscar "joao" e achar "João". */
export function searchKey(text: string): string {
  return text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().trim();
}

/** Divisão entre pessoas, igual ao backend: a sobra vai um centavo por pessoa, a partir da 1ª. */
export function splitShares(totalCents: number, people: number): number[] {
  const base = Math.floor(totalCents / people);
  const remainder = totalCents - base * people;
  return Array.from({ length: people }, (_, i) => (i < remainder ? base + 1 : base));
}

/** Mesma divisão do backend: centavos que sobram vão para a 1ª parcela. */
export function splitInstallments(totalCents: number, count: number): number[] {
  const base = Math.floor(totalCents / count);
  const remainder = totalCents - base * count;
  return Array.from({ length: count }, (_, i) => (i === 0 ? base + remainder : base));
}

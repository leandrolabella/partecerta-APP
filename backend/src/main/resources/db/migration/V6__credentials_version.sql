-- Muda a cada troca de senha, redefinição ou ativação da verificação em duas etapas. Cada login guarda o valor
-- do momento em que entrou; um login com valor antigo deixa de valer, mesmo que estivesse em andamento.
alter table users add column credentials_version integer not null default 0;

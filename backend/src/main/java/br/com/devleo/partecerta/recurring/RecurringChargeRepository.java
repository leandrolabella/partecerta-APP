package br.com.devleo.partecerta.recurring;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RecurringChargeRepository extends JpaRepository<RecurringCharge, Long> {

    boolean existsByCardId(Long cardId);

    @Query("select count(r) from RecurringCharge r where r.card.user.id = :userId")
    long countByUserId(Long userId);

    @Query("select count(r) > 0 from RecurringCharge r join r.people person where person.id = :personId")
    boolean existsByPersonId(Long personId);

    @Query("""
            select r from RecurringCharge r
            join fetch r.card c
            where c.user.id = :userId
            order by lower(r.description), r.id
            """)
    List<RecurringCharge> findAllByUserId(Long userId);

    @Query("""
            select r from RecurringCharge r
            join fetch r.card c
            where r.id = :id and c.user.id = :userId
            """)
    Optional<RecurringCharge> findByIdAndUserId(Long id, Long userId);

    /**
     * Cobranças que podem cair na fatura {@code month} (dia 1) de um cartão: já começaram e não foram encerradas
     * antes. O prazo (quantidade de cobranças) é conferido depois, em {@link RecurringCharge#isChargedIn}.
     */
    @Query("""
            select r from RecurringCharge r
            join fetch r.card c
            where c.id = :cardId and c.user.id = :userId
              and r.firstMonth <= :month and (r.endMonth is null or r.endMonth >= :month)
            """)
    List<RecurringCharge> findCandidatesOfCard(Long userId, Long cardId, LocalDate month);

    /** Como {@link #findCandidatesOfCard}, em todos os cartões do usuário. */
    @Query("""
            select r from RecurringCharge r
            join fetch r.card c
            where c.user.id = :userId
              and r.firstMonth <= :month and (r.endMonth is null or r.endMonth >= :month)
            """)
    List<RecurringCharge> findCandidatesOfUser(Long userId, LocalDate month);
}

package br.com.devleo.partecerta.person;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PersonRepository extends JpaRepository<Person, Long> {

    long countByUserId(Long userId);

    /** O dono aparece primeiro, depois as outras pessoas em ordem alfabética. */
    @Query("select p from Person p where p.user.id = :userId order by p.owner desc, lower(p.name)")
    List<Person> findAllByUserId(Long userId);

    Optional<Person> findByIdAndUserId(Long id, Long userId);

    Optional<Person> findByUserIdAndOwnerTrue(Long userId);

    @Query("""
            select count(p) > 0 from Person p
            where p.user.id = :userId and lower(p.name) = lower(:name) and (:exceptId is null or p.id <> :exceptId)
            """)
    boolean existsByName(Long userId, String name, Long exceptId);
}

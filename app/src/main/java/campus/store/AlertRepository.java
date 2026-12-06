package campus.store;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AlertRepository extends JpaRepository<AlertRecord, String> {

    List<AlertRecord> findByCreatedAtBetweenOrderByCreatedAtAsc(long from, long to);
}

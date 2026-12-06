package kwh.cofshop.cart.repository;

import jakarta.persistence.LockModeType;
import kwh.cofshop.cart.domain.Cart;
import kwh.cofshop.cart.repository.custom.CartRepositoryCustom;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface CartRepository extends JpaRepository<Cart, Long>, CartRepositoryCustom {

    Optional<Cart> findByMemberId(Long memberId);

    @org.springframework.data.jpa.repository.Modifying
    @Query(value = """
            INSERT INTO cart (member_id)
            SELECT m.member_id FROM member m WHERE m.member_id = :memberId
            ON DUPLICATE KEY UPDATE cart_id = cart_id
            """, nativeQuery = true)
    void ensureCartExists(@Param("memberId") Long memberId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Cart c WHERE c.member.id = :memberId")
    Optional<Cart> findByMemberIdWithLock(@Param("memberId") Long memberId);

    boolean existsByMemberId(Long memberId);
}

package kwh.cofshop.coupon.repository.custom;

import kwh.cofshop.coupon.domain.MemberCoupon;

import java.time.LocalDate;
import java.util.Optional;

public interface MemberCouponRepositoryCustom {

    Optional<MemberCoupon> findValidCouponByMemberCouponId(Long memberCouponId, Long memberId, LocalDate today);
}

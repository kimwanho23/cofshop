package kwh.cofshop.cart.repository.custom;

import kwh.cofshop.cart.dto.response.CartItemResponseDto;

import java.util.List;

public interface CartItemRepositoryCustom {

    List<CartItemResponseDto> findCartItemsByMemberId(Long id);

    Long sumTotalPriceByMemberId(Long memberId);

    void deleteAllByCartId(Long cartId);
}

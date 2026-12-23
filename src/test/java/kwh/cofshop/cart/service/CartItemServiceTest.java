package kwh.cofshop.cart.service;

import kwh.cofshop.cart.domain.Cart;
import kwh.cofshop.cart.domain.CartItem;
import kwh.cofshop.cart.dto.request.CartItemRequestDto;
import kwh.cofshop.cart.dto.response.CartItemResponseDto;
import kwh.cofshop.cart.mapper.CartItemMapper;
import kwh.cofshop.cart.repository.CartItemRepository;
import kwh.cofshop.cart.repository.CartRepository;
import kwh.cofshop.global.exception.BadRequestException;
import kwh.cofshop.global.exception.BusinessException;
import kwh.cofshop.item.api.ItemReadPort;
import kwh.cofshop.item.domain.Item;
import kwh.cofshop.item.domain.ItemOption;
import kwh.cofshop.member.domain.Member;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CartItemServiceTest {

    @Mock
    private CartItemMapper cartItemMapper;

    @Mock
    private ItemReadPort itemReadPort;

    @Mock
    private CartRepository cartRepository;

    @Mock
    private CartItemRepository cartItemRepository;

    @InjectMocks
    private CartItemService cartItemService;

    @Test
    @DisplayName("장바구니 단건 추가: 장바구니 없음")
    void addCartItem_cartNotFound() {
        when(cartRepository.findByMemberIdWithLock(anyLong())).thenReturn(Optional.empty());

        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setItemId(10L);
        requestDto.setOptionId(100L);
        requestDto.setQuantity(1);

        assertThatThrownBy(() -> cartItemService.addCartItem(requestDto, 1L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("장바구니 단건 추가: 수량이 0 이하이면 실패")
    void addCartItem_invalidQuantity() {
        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setItemId(10L);
        requestDto.setOptionId(100L);
        requestDto.setQuantity(0);

        assertThatThrownBy(() -> cartItemService.addCartItem(requestDto, 1L))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(cartRepository, itemReadPort, cartItemRepository, cartItemMapper);
    }

    @Test
    @DisplayName("장바구니 단건 추가: 상품 없음")
    void addCartItem_itemNotFound() {
        Cart cart = createCartWithId(1L);
        when(cartRepository.findByMemberIdWithLock(1L)).thenReturn(Optional.of(cart));
        when(itemReadPort.findItemById(10L)).thenReturn(Optional.empty());

        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setItemId(10L);
        requestDto.setOptionId(100L);
        requestDto.setQuantity(1);

        assertThatThrownBy(() -> cartItemService.addCartItem(requestDto, 1L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("장바구니 단건 추가: 옵션 없음")
    void addCartItem_optionNotFound() {
        Cart cart = createCartWithId(1L);
        Item item = createItem(1000);

        when(cartRepository.findByMemberIdWithLock(1L)).thenReturn(Optional.of(cart));
        when(itemReadPort.findItemById(10L)).thenReturn(Optional.of(item));
        when(itemReadPort.findItemOptionById(100L)).thenReturn(Optional.empty());

        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setItemId(10L);
        requestDto.setOptionId(100L);
        requestDto.setQuantity(1);

        assertThatThrownBy(() -> cartItemService.addCartItem(requestDto, 1L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("장바구니 단건 추가: 기존 아이템 수량 증가")
    void addCartItem_existingItem() {
        Cart cart = createCartWithId(1L);
        Item item = createItem(1000);
        ItemOption option = createOption(item, 200, 100);
        ReflectionTestUtils.setField(option, "id", 100L);

        CartItem existing = CartItem.builder()
                .cart(cart)
                .item(item)
                .itemOption(option)
                .quantity(1)
                .build();

        CartItemResponseDto responseDto = new CartItemResponseDto();

        when(cartRepository.findByMemberIdWithLock(1L)).thenReturn(Optional.of(cart));
        when(itemReadPort.findItemById(10L)).thenReturn(Optional.of(item));
        when(itemReadPort.findItemOptionById(100L)).thenReturn(Optional.of(option));
        when(cartItemRepository.findByCartIdAndItemOptionIdWithLock(1L, 100L)).thenReturn(Optional.of(existing));
        when(cartItemMapper.toResponseDto(existing)).thenReturn(responseDto);

        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setItemId(10L);
        requestDto.setOptionId(100L);
        requestDto.setQuantity(2);

        CartItemResponseDto result = cartItemService.addCartItem(requestDto, 1L);

        assertThat(result).isSameAs(responseDto);
        assertThat(existing.getQuantity()).isEqualTo(3);
        verify(cartItemRepository, never()).save(existing);
    }

    @Test
    @DisplayName("장바구니 단건 추가: 수량 합계 오버플로우면 실패")
    void addCartItem_existingItem_overflow() {
        Cart cart = createCartWithId(1L);
        Item item = createItem(1000);
        ItemOption option = createOption(item, 200, 100);
        ReflectionTestUtils.setField(option, "id", 100L);

        CartItem existing = CartItem.builder()
                .cart(cart)
                .item(item)
                .itemOption(option)
                .quantity(Integer.MAX_VALUE)
                .build();

        when(cartRepository.findByMemberIdWithLock(1L)).thenReturn(Optional.of(cart));
        when(itemReadPort.findItemById(10L)).thenReturn(Optional.of(item));
        when(itemReadPort.findItemOptionById(100L)).thenReturn(Optional.of(option));
        when(cartItemRepository.findByCartIdAndItemOptionIdWithLock(1L, 100L)).thenReturn(Optional.of(existing));

        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setItemId(10L);
        requestDto.setOptionId(100L);
        requestDto.setQuantity(1);

        assertThatThrownBy(() -> cartItemService.addCartItem(requestDto, 1L))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("장바구니 단건 추가: 신규 아이템 저장")
    void addCartItem_newItem() {
        Cart cart = createCartWithId(1L);
        Item item = createItem(1000);
        ItemOption option = createOption(item, 200, 100);
        ReflectionTestUtils.setField(option, "id", 100L);

        when(cartRepository.findByMemberIdWithLock(1L)).thenReturn(Optional.of(cart));
        when(itemReadPort.findItemById(10L)).thenReturn(Optional.of(item));
        when(itemReadPort.findItemOptionById(100L)).thenReturn(Optional.of(option));
        when(cartItemRepository.findByCartIdAndItemOptionIdWithLock(1L, 100L)).thenReturn(Optional.empty());
        when(cartItemMapper.toResponseDto(org.mockito.ArgumentMatchers.any(CartItem.class)))
                .thenReturn(new CartItemResponseDto());

        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setItemId(10L);
        requestDto.setOptionId(100L);
        requestDto.setQuantity(2);

        cartItemService.addCartItem(requestDto, 1L);

        verify(cartItemRepository).save(org.mockito.ArgumentMatchers.any(CartItem.class));
        assertThat(cart.getCartItems()).hasSize(1);
    }

    @Test
    @DisplayName("장바구니 목록 추가")
    void addCartItemList() {
        Cart cart = createCartWithId(1L);
        Item item = createItem(1000);
        ItemOption option = createOption(item, 200, 100);
        ReflectionTestUtils.setField(option, "id", 100L);

        when(cartRepository.findByMemberIdWithLock(1L)).thenReturn(Optional.of(cart));
        when(itemReadPort.findItemById(10L)).thenReturn(Optional.of(item));
        when(itemReadPort.findItemOptionById(100L)).thenReturn(Optional.of(option));
        when(cartItemRepository.findByCartIdAndItemOptionIdWithLock(1L, 100L)).thenReturn(Optional.empty());
        when(cartItemMapper.toResponseDto(org.mockito.ArgumentMatchers.any(CartItem.class)))
                .thenReturn(new CartItemResponseDto());

        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setItemId(10L);
        requestDto.setOptionId(100L);
        requestDto.setQuantity(1);

        List<CartItemResponseDto> results = cartItemService.addCartItemList(List.of(requestDto), 1L);

        assertThat(results).hasSize(1);
    }

    @Test
    @DisplayName("장바구니 목록 추가: 여러 건이어도 장바구니 생성과 잠금은 한 번만 실행")
    void addCartItemList_multipleItems_locksCartOnce() {
        Cart cart = createCartWithId(1L);
        Item item = createItem(1000);
        when(cartRepository.findByMemberIdWithLock(1L)).thenReturn(Optional.of(cart));
        when(itemReadPort.findItemById(10L)).thenReturn(Optional.of(item));
        for (long optionId : List.of(100L, 101L)) {
            ItemOption option = createOption(item, 200, 100);
            ReflectionTestUtils.setField(option, "id", optionId);
            when(itemReadPort.findItemOptionById(optionId)).thenReturn(Optional.of(option));
            when(cartItemRepository.findByCartIdAndItemOptionIdWithLock(1L, optionId)).thenReturn(Optional.empty());
        }

        cartItemService.addCartItemList(List.of(cartRequest(100L, 1), cartRequest(101L, 2)), 1L);

        verify(cartRepository, times(1)).ensureCartExists(1L);
        verify(cartRepository, times(1)).findByMemberIdWithLock(1L);
        assertThat(cart.getCartItems()).extracting(CartItem::getQuantity).containsExactly(1, 2);
    }

    @Test
    @DisplayName("장바구니 목록 추가: 빈 목록이면 장바구니를 만들지 않음")
    void addCartItemList_empty() {
        assertThat(cartItemService.addCartItemList(List.of(), 1L)).isEmpty();

        verifyNoInteractions(cartRepository);
    }

    @Test
    @DisplayName("장바구니 목록 추가: 첫 수량이 잘못되면 장바구니를 만들기 전에 거부")
    void addCartItemList_invalidFirstQuantity() {
        assertThatThrownBy(() -> cartItemService.addCartItemList(List.of(cartRequest(100L, 0)), 1L))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(cartRepository);
    }

    @Test
    @DisplayName("장바구니 아이템 삭제: 장바구니 없음")
    void deleteCartItemByOptionId_cartNotFound() {
        when(cartRepository.findByMemberId(anyLong())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cartItemService.deleteCartItemByOptionId(1L, 100L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("장바구니 아이템 삭제: 아이템 없음")
    void deleteCartItemByOptionId_itemNotFound() {
        Cart cart = createCartWithId(1L);
        when(cartRepository.findByMemberId(1L)).thenReturn(Optional.of(cart));
        when(cartItemRepository.findByCartIdAndItemOptionId(1L, 100L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cartItemService.deleteCartItemByOptionId(1L, 100L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("장바구니 아이템 삭제: 성공")
    void deleteCartItemByOptionId_success() {
        Cart cart = createCartWithId(1L);
        CartItem cartItem = CartItem.builder().cart(cart).quantity(1).build();

        when(cartRepository.findByMemberId(1L)).thenReturn(Optional.of(cart));
        when(cartItemRepository.findByCartIdAndItemOptionId(1L, 100L)).thenReturn(Optional.of(cartItem));

        cartItemService.deleteCartItemByOptionId(1L, 100L);

        verify(cartItemRepository).delete(cartItem);
    }

    @Test
    @DisplayName("장바구니 수량 변경: 성공")
    void changeQuantity_success() {
        Cart cart = createCartWithId(1L);
        Item item = createItem(1000);
        ItemOption option = createOption(item, 200, 100);
        ReflectionTestUtils.setField(option, "id", 100L);

        CartItem cartItem = CartItem.builder()
                .cart(cart)
                .item(item)
                .itemOption(option)
                .quantity(1)
                .build();

        when(cartRepository.findByMemberId(1L)).thenReturn(Optional.of(cart));
        when(cartItemRepository.findByCartIdAndItemOptionId(1L, 100L)).thenReturn(Optional.of(cartItem));

        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setOptionId(100L);
        requestDto.setQuantity(5);
        requestDto.setItemId(999L);
        assertThatThrownBy(() -> cartItemService.changeQuantity(1L, requestDto))
                .isInstanceOf(BusinessException.class);
        assertThat(cartItem.getQuantity()).isEqualTo(1);
        requestDto.setItemId(item.getId());

        cartItemService.changeQuantity(1L, requestDto);

        assertThat(cartItem.getQuantity()).isEqualTo(5);
    }

    @Test
    @DisplayName("장바구니 수량 변경: 수량이 0 이하이면 실패")
    void changeQuantity_invalidQuantity() {
        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setOptionId(100L);
        requestDto.setQuantity(0);

        assertThatThrownBy(() -> cartItemService.changeQuantity(1L, requestDto))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(cartRepository, cartItemRepository);
    }

    @Test
    @DisplayName("장바구니 목록 조회")
    void getCartItemsByMemberId() {
        when(cartRepository.existsByMemberId(1L)).thenReturn(true);
        when(cartItemRepository.findCartItemsByMemberId(1L)).thenReturn(List.of(new CartItemResponseDto()));

        List<CartItemResponseDto> results = cartItemService.getCartItemsByMemberId(1L);

        assertThat(results).hasSize(1);
    }

    @Test
    @DisplayName("장바구니 전체 삭제")
    void deleteCartItemAll() {
        Cart cart = createCartWithId(1L);
        when(cartRepository.findByMemberId(1L)).thenReturn(Optional.of(cart));

        cartItemService.deleteCartItemAll(1L);

        verify(cartItemRepository).deleteAllByCartId(1L);
    }

    @Test
    @DisplayName("장바구니 합계 계산")
    void calculateTotalPrice() {
        when(cartRepository.existsByMemberId(1L)).thenReturn(true);
        when(cartItemRepository.sumTotalPriceByMemberId(1L)).thenReturn(2900L);

        int totalPrice = cartItemService.calculateTotalPrice(1L);

        assertThat(totalPrice).isEqualTo(2900);
    }

    @Test
    @DisplayName("장바구니 합계 계산: int 범위를 넘는 금액이면 실패")
    void calculateTotalPrice_overflow() {
        when(cartRepository.existsByMemberId(1L)).thenReturn(true);
        when(cartItemRepository.sumTotalPriceByMemberId(1L)).thenReturn((long) Integer.MAX_VALUE + 1L);

        assertThatThrownBy(() -> cartItemService.calculateTotalPrice(1L))
                .isInstanceOf(BadRequestException.class);
    }

    private CartItemRequestDto cartRequest(Long optionId, int quantity) {
        CartItemRequestDto requestDto = new CartItemRequestDto();
        requestDto.setItemId(10L);
        requestDto.setOptionId(optionId);
        requestDto.setQuantity(quantity);
        return requestDto;
    }

    private Cart createCartWithId(Long id) {
        Member member = Member.builder()
                .id(1L)
                .email("user@example.com")
                .memberName("사용자")
                .memberPwd("pw")
                .tel("01012341234")
                .build();
        Cart cart = new Cart(member);
        ReflectionTestUtils.setField(cart, "id", id);
        return cart;
    }

    private Item createItem(int price) {
        Item item = Item.builder()
                .itemName("커피")
                .price(price)
                .deliveryFee(0)
                .origin("브라질")
                .itemLimit(10)
                .seller(Member.builder()
                        .id(2L)
                        .email("seller@example.com")
                        .memberName("판매자")
                        .memberPwd("pw")
                        .tel("01099998888")
                        .build())
                .build();
        ReflectionTestUtils.setField(item, "id", (long) price);
        return item;
    }

    private ItemOption createOption(Item item, int additionalPrice, int stock) {
        return ItemOption.builder()
                .item(item)
                .additionalPrice(additionalPrice)
                .stock(stock)
                .build();
    }
}

package kwh.cofshop.item.repository.query;

import kwh.cofshop.item.dto.response.CategoryResponseDto;

import java.util.List;
import java.util.Optional;

public interface CategoryRepositoryCustom {

    Optional<CategoryResponseDto> findCategoryResponseById(Long categoryId);

    List<CategoryResponseDto> findChildCategoryResponses(Long parentId);

    List<CategoryResponseDto> findAllCategoryResponses();

    boolean existsByParentCategoryId(Long parentId);
}

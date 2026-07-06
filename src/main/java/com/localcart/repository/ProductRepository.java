package com.localcart.repository;

import com.localcart.entity.Product;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {
    
    Optional<Product> findBySlug(String slug);
    
    boolean existsBySlug(String slug);
    
    List<Product> findByVendorId(Long vendorId);
    
    List<Product> findByCategoryId(Long categoryId);
    
        @Query("SELECT p FROM Product p JOIN p.vendor v WHERE p.isActive = true AND p.deletedAt IS NULL " +
            "AND v.status = com.localcart.entity.enums.VendorStatus.APPROVED")
    Page<Product> findAllActiveProducts(Pageable pageable);
    
    @Query("SELECT p FROM Product p WHERE p.vendor.id = :vendorId AND p.deletedAt IS NULL")
    Page<Product> findByVendorIdWithPagination(@Param("vendorId") Long vendorId, Pageable pageable);
    
        @Query("SELECT p FROM Product p JOIN p.vendor v WHERE p.category.id = :categoryId AND p.isActive = true " +
            "AND p.deletedAt IS NULL AND v.status = com.localcart.entity.enums.VendorStatus.APPROVED")
    Page<Product> findByCategoryIdAndActive(@Param("categoryId") Long categoryId, Pageable pageable);
    
        @Query("SELECT p FROM Product p JOIN p.vendor v WHERE p.isFeatured = true AND p.isActive = true " +
            "AND p.deletedAt IS NULL AND v.status = com.localcart.entity.enums.VendorStatus.APPROVED")
    List<Product> findFeaturedProducts(Pageable pageable);
    
        @Query("SELECT p FROM Product p JOIN p.vendor v WHERE (LOWER(p.name) LIKE LOWER(CONCAT('%', :keyword, '%')) " +
           "OR LOWER(p.description) LIKE LOWER(CONCAT('%', :keyword, '%'))) " +
            "AND p.isActive = true AND p.deletedAt IS NULL " +
            "AND v.status = com.localcart.entity.enums.VendorStatus.APPROVED")
    Page<Product> searchProducts(@Param("keyword") String keyword, Pageable pageable);

        @Query("SELECT p FROM Product p JOIN p.vendor v " +
            "WHERE p.isActive = true AND p.deletedAt IS NULL " +
            "AND v.status = com.localcart.entity.enums.VendorStatus.APPROVED " +
            "AND (:zipCode IS NULL OR LOWER(v.businessZipCode) = LOWER(:zipCode)) " +
            "AND (:categoryId IS NULL OR p.category.id = :categoryId) " +
            "AND (:keyword IS NULL OR :keyword = '' OR " +
            "LOWER(p.name) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
            "LOWER(p.description) LIKE LOWER(CONCAT('%', :keyword, '%')))")
        Page<Product> searchProductsByLocation(
             @Param("keyword") String keyword,
             @Param("categoryId") Long categoryId,
             @Param("zipCode") String zipCode,
             Pageable pageable);
    
    @Query("SELECT p FROM Product p WHERE p.stock < :threshold AND p.isActive = true AND p.deletedAt IS NULL")
    List<Product> findByStockLessThan(@Param("threshold") int threshold);

    Long countByIsActiveTrue();

    Long countByStockLessThanEqual(int threshold);

    @Query("SELECT COUNT(p) FROM Product p WHERE p.vendor.id = :vendorId AND p.deletedAt IS NULL")
    Long countByVendorIdAndNotDeleted(@Param("vendorId") Long vendorId);

    @Query("SELECT COUNT(p) FROM Product p WHERE p.vendor.id = :vendorId AND p.isActive = true AND p.deletedAt IS NULL")
    Long countActiveByVendorIdAndNotDeleted(@Param("vendorId") Long vendorId);
}

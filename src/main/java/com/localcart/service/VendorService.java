package com.localcart.service;

import com.localcart.dto.vendor.*;
import com.localcart.entity.User;
import com.localcart.entity.Vendor;
import com.localcart.entity.Role;
import com.localcart.entity.VendorDocument;
import com.localcart.entity.enums.RoleType;
import com.localcart.entity.enums.AdminActionTargetType;
import com.localcart.entity.enums.AdminActionType;
import com.localcart.entity.enums.VendorDocumentType;
import com.localcart.entity.enums.VendorStatus;
import com.localcart.exception.PaymentException;
import com.localcart.dto.vendor.VendorDocumentUploadRequest;
import com.localcart.repository.VendorRepository;
import com.localcart.repository.UserRepository;
import com.localcart.repository.RoleRepository;
import com.localcart.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Vendor Service
 * 
 * Responsibilities:
 * - Vendor registration and onboarding
 * - Vendor profile management
 * - Vendor approval workflow (for admin)
 * - Vendor dashboard statistics
 * - Vendor financial operations
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VendorService {

    private final VendorRepository vendorRepository;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final ProductRepository productRepository;
    private final VendorDocumentService vendorDocumentService;
    private final WebhookService webhookService;
    private final AdminActionHistoryService adminActionHistoryService;

    /**
     * Register a new vendor (user applies to become a vendor)
     * 
     * @param userId User ID of the applicant
     * @param request Vendor registration details
     * @return Vendor DTO
     */
    @Transactional
    public VendorDto registerVendor(Long userId, VendorRegistrationRequest request) {
        log.info("Registering new vendor for user ID: {}", userId);
        
        // Get user
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new PaymentException("User not found", "USER_NOT_FOUND"));
        
        // Check if user already has a vendor account
        if (user.getVendor() != null) {
            throw new PaymentException("User already has a vendor account", "VENDOR_ALREADY_EXISTS");
        }
        
        // Check if business name is unique
        if (vendorRepository.findByBusinessName(request.getBusinessName()).isPresent()) {
            throw new PaymentException("Business name already exists", "BUSINESS_NAME_EXISTS");
        }
        
        // Create vendor entity
        Vendor vendor = Vendor.builder()
            .user(user)
            .businessName(request.getBusinessName())
            .description(request.getDescription())
            .businessEmail(request.getBusinessEmail())
            .businessPhone(request.getBusinessPhone())
            .businessAddress(request.getBusinessAddress())
            .businessZipCode(request.getBusinessZipCode())
            .shopPincode(request.getShopPincode()) // Location-based search pincode
            .website(request.getWebsite())
            .taxId(request.getTaxId())
            .gstinNumber(request.getGstinNumber())
            .fassaiNumber(request.getFassaiNumber())
            .shopCertificateNumber(request.getShopCertificateNumber())
            .businessRegistrationNumber(request.getBusinessRegistrationNumber())
            .businessLicense(request.getBusinessLicense())
            .businessType(request.getBusinessType())
            .bankAccountNumber(request.getBankAccountNumber()) // TODO: Encrypt this
            .bankName(request.getBankName())
            .bankBranch(request.getBankBranch())
            .ifscCode(request.getIfscCode())
            .accountHolderName(request.getAccountHolderName())
            .returnAddress(request.getReturnAddress())
            .returnPolicy(request.getReturnPolicy())
            .shippingPolicy(request.getShippingPolicy())
            .vendorPhotoUrl(request.getVendorPhotoUrl())
            .vendorSignatureUrl(request.getVendorSignatureUrl())
            .kycDocumentUrl(request.getShopOwnershipCertificateUrl())
            .status(VendorStatus.PENDING)
            .totalSales(BigDecimal.ZERO)
            .totalOrders(0L)
            .pendingPayout(BigDecimal.ZERO)
            .totalReviews(0)
            .commissionRate(new BigDecimal("15.00")) // Default 15%
            .build();
        
        vendor = vendorRepository.save(vendor);
        
        // Add VENDOR role to user
        Role vendorRole = roleRepository.findByName(RoleType.VENDOR)
            .orElseThrow(() -> new PaymentException("Vendor role not found", "ROLE_NOT_FOUND"));
        user.getRoles().add(vendorRole);
        userRepository.save(user);

        uploadRegistrationDocumentIfPresent(vendor.getId(), VendorDocumentType.GSTIN_CERTIFICATE, request.getGstinCertificateUrl(), request.getGstinNumber(), "GSTIN certificate uploaded during registration");
        uploadRegistrationDocumentIfPresent(vendor.getId(), VendorDocumentType.FASSAI_CERTIFICATE, request.getFassaiCertificateUrl(), request.getFassaiNumber(), "FASSAI certificate uploaded during registration");
        uploadRegistrationDocumentIfPresent(vendor.getId(), VendorDocumentType.SHOP_OWNERSHIP_CERTIFICATE, request.getShopOwnershipCertificateUrl(), request.getShopCertificateNumber(), "Shop ownership certificate uploaded during registration");
        uploadRegistrationDocumentIfPresent(vendor.getId(), VendorDocumentType.VENDOR_PHOTO, request.getVendorPhotoUrl(), null, "Vendor photo uploaded during registration");
        uploadRegistrationDocumentIfPresent(vendor.getId(), VendorDocumentType.VENDOR_SIGNATURE, request.getVendorSignatureUrl(), null, "Vendor signature uploaded during registration");
        
        log.info("Vendor registration successful. Vendor ID: {}, Status: PENDING", vendor.getId());
        
        // Trigger webhook for vendor application
        webhookService.triggerVendorApplicationSubmitted(vendor);
        
        return convertToDto(vendor);
    }

    private void uploadRegistrationDocumentIfPresent(Long vendorId, VendorDocumentType documentType, String documentUrl, String documentNumber, String uploadNotes) {
        if (documentUrl == null || documentUrl.isBlank()) {
            return;
        }

        VendorDocumentUploadRequest request = VendorDocumentUploadRequest.builder()
                .documentType(documentType)
                .documentUrl(documentUrl)
                .fileName(documentType.name().toLowerCase() + ".uploaded")
                .mimeType(documentType == VendorDocumentType.VENDOR_PHOTO || documentType == VendorDocumentType.VENDOR_SIGNATURE ? "image/*" : "application/pdf")
                .documentNumber(documentNumber)
                .uploadNotes(uploadNotes)
                .build();

        vendorDocumentService.uploadDocument(vendorId, request);
    }

    /**
     * Get vendor by ID
     */
    @Transactional(readOnly = true)
    public VendorDto getVendorById(Long vendorId) {
        Vendor vendor = vendorRepository.findById(vendorId)
            .orElseThrow(() -> new PaymentException("Vendor not found", "VENDOR_NOT_FOUND"));
        return convertToDto(vendor);
    }

    /**
     * Get vendor by user ID
     */
    @Transactional(readOnly = true)
    public VendorDto getVendorByUserId(Long userId) {
        Vendor vendor = vendorRepository.findByUserId(userId)
            .orElseThrow(() -> new PaymentException("Vendor not found for this user", "VENDOR_NOT_FOUND"));
        return convertToDto(vendor);
    }

    /**
     * Update vendor profile
     */
    @Transactional
    public VendorDto updateVendor(Long vendorId, Long userId, VendorUpdateRequest request) {
        Vendor vendor = vendorRepository.findById(vendorId)
            .orElseThrow(() -> new PaymentException("Vendor not found", "VENDOR_NOT_FOUND"));
        
        // Verify ownership
        if (!vendor.getUser().getId().equals(userId)) {
            throw new PaymentException("Unauthorized to update this vendor", "UNAUTHORIZED");
        }
        
        // Update fields (optional fields)
        if (request.getBusinessName() != null) {
            // Check uniqueness
            Optional<Vendor> existing = vendorRepository.findByBusinessName(request.getBusinessName());
            if (existing.isPresent() && !existing.get().getId().equals(vendorId)) {
                throw new PaymentException("Business name already exists", "BUSINESS_NAME_EXISTS");
            }
            vendor.setBusinessName(request.getBusinessName());
        }
        if (request.getDescription() != null) vendor.setDescription(request.getDescription());
        if (request.getBusinessEmail() != null) vendor.setBusinessEmail(request.getBusinessEmail());
        if (request.getBusinessPhone() != null) vendor.setBusinessPhone(request.getBusinessPhone());
        if (request.getBusinessAddress() != null) vendor.setBusinessAddress(request.getBusinessAddress());
        if (request.getBusinessZipCode() != null) vendor.setBusinessZipCode(request.getBusinessZipCode());
        if (request.getWebsite() != null) vendor.setWebsite(request.getWebsite());
        if (request.getLogoUrl() != null) vendor.setLogoUrl(request.getLogoUrl());
        if (request.getReturnAddress() != null) vendor.setReturnAddress(request.getReturnAddress());
        if (request.getReturnPolicy() != null) vendor.setReturnPolicy(request.getReturnPolicy());
        if (request.getShippingPolicy() != null) vendor.setShippingPolicy(request.getShippingPolicy());
        if (request.getMinimumOrderValue() != null) vendor.setMinimumOrderValue(request.getMinimumOrderValue());
        if (request.getFreeShippingThreshold() != null) vendor.setFreeShippingThreshold(request.getFreeShippingThreshold());
        
        // Bank details (should require additional verification in production)
        if (request.getBankAccountNumber() != null) vendor.setBankAccountNumber(request.getBankAccountNumber());
        if (request.getBankName() != null) vendor.setBankName(request.getBankName());
        if (request.getBankBranch() != null) vendor.setBankBranch(request.getBankBranch());
        if (request.getIfscCode() != null) vendor.setIfscCode(request.getIfscCode());
        if (request.getAccountHolderName() != null) vendor.setAccountHolderName(request.getAccountHolderName());
        
        vendor = vendorRepository.save(vendor);
        
        log.info("Vendor profile updated. Vendor ID: {}", vendorId);
        
        return convertToDto(vendor);
    }

    /**
     * Approve or reject vendor (Admin only)
     */
    @Transactional
    public VendorDto approveVendor(Long vendorId, Long adminUserId, VendorStatus newStatus, String reason, BigDecimal commissionRate) {
        Vendor vendor = vendorRepository.findById(vendorId)
            .orElseThrow(() -> new PaymentException("Vendor not found", "VENDOR_NOT_FOUND"));
        
        User admin = userRepository.findById(adminUserId)
            .orElseThrow(() -> new PaymentException("Admin user not found", "USER_NOT_FOUND"));

        User vendorUser = vendor.getUser();
        
        String targetLabel = vendor.getBusinessName();

        if (newStatus == VendorStatus.APPROVED) {
            vendor.setStatus(VendorStatus.APPROVED);
            vendor.setApprovedAt(LocalDate.now());
            vendor.setApprovedBy(admin);
            vendor.setRejectionReason(null);
            vendor.setIsDeleted(false);
            vendor.setDeletedAt(null);

            if (vendorUser != null) {
                vendorUser.setIsDeleted(false);
                vendorUser.setDeletedAt(null);
                vendorUser.setIsActive(true);
                vendorUser.setSuspensionReason(null);
                vendorUser.setAccountLockedUntil(null);
            }
            
            if (commissionRate != null) {
                vendor.setCommissionRate(commissionRate);
            }
            
            log.info("Vendor approved. Vendor ID: {}, Approved by: {}", vendorId, adminUserId);

            // Trigger webhook for vendor approval
            webhookService.triggerVendorApproved(vendor);
        } else if (newStatus == VendorStatus.REJECTED) {
            vendor.setStatus(VendorStatus.REJECTED);
            vendor.setRejectionReason(reason);
            vendor.setIsDeleted(false);
            vendor.setDeletedAt(null);

            if (vendorUser != null) {
                vendorUser.setIsDeleted(false);
                vendorUser.setDeletedAt(null);
            }
            
            log.info("Vendor rejected. Vendor ID: {}, Reason: {}", vendorId, reason);
        } else if (newStatus == VendorStatus.SUSPENDED) {
            vendor.setStatus(VendorStatus.SUSPENDED);
            vendor.setRejectionReason(reason);
            vendor.setIsDeleted(false);
            vendor.setDeletedAt(null);

            if (vendorUser != null) {
                vendorUser.setIsDeleted(false);
                vendorUser.setDeletedAt(null);
                vendorUser.setIsActive(false);
                vendorUser.setSuspensionReason(reason);
                vendorUser.setAccountLockedUntil(null);
            }
            
            log.info("Vendor suspended. Vendor ID: {}, Reason: {}", vendorId, reason);
        }

        vendor = vendorRepository.save(vendor);
        if (vendorUser != null) {
            userRepository.save(vendorUser);
        }
        AdminActionType actionType = switch (newStatus) {
            case APPROVED -> AdminActionType.APPROVE;
            case REJECTED -> AdminActionType.REJECT;
            case SUSPENDED -> AdminActionType.SUSPEND;
            default -> AdminActionType.APPROVE;
        };
        adminActionHistoryService.recordAction(
                AdminActionTargetType.VENDOR,
                vendor.getId(),
                targetLabel,
                actionType,
                reason,
                adminUserId);
        
        return convertToDto(vendor);
    }

    @Transactional
    public VendorDto banVendor(Long vendorId, Long adminUserId, String reason) {
        Vendor vendor = vendorRepository.findById(vendorId)
            .orElseThrow(() -> new PaymentException("Vendor not found", "VENDOR_NOT_FOUND"));

        User admin = userRepository.findById(adminUserId)
            .orElseThrow(() -> new PaymentException("Admin user not found", "USER_NOT_FOUND"));

        String banReason = (reason == null || reason.isBlank())
                ? "You are banned. Please connect helpdesk for verification."
                : reason;

        vendor.setStatus(VendorStatus.SUSPENDED);
        vendor.setIsDeleted(true);
        vendor.setDeletedAt(LocalDateTime.now());
        vendor.setRejectionReason(banReason);

        User user = vendor.getUser();
        user.setIsActive(false);
        user.setIsDeleted(true);
        user.setDeletedAt(LocalDateTime.now());
        user.setSuspensionReason(banReason);
        user.setAccountLockedUntil(null);

        vendor = vendorRepository.save(vendor);
        userRepository.save(user);

        adminActionHistoryService.recordAction(
            AdminActionTargetType.VENDOR,
            vendor.getId(),
            vendor.getBusinessName(),
            AdminActionType.BAN,
            banReason,
            adminUserId);

        log.info("Vendor banned. Vendor ID: {}, Admin ID: {}", vendorId, admin.getId());
        return convertToDto(vendor);
    }

    @Transactional
    public VendorDto restoreVendor(Long vendorId, Long adminUserId) {
        Vendor vendor = vendorRepository.findById(vendorId)
            .orElseThrow(() -> new PaymentException("Vendor not found", "VENDOR_NOT_FOUND"));

        User admin = userRepository.findById(adminUserId)
            .orElseThrow(() -> new PaymentException("Admin user not found", "USER_NOT_FOUND"));

        vendor.setIsDeleted(false);
        vendor.setDeletedAt(null);
        if (vendor.getStatus() == VendorStatus.SUSPENDED) {
            vendor.setStatus(VendorStatus.APPROVED);
        }

        User user = vendor.getUser();
        user.setIsDeleted(false);
        user.setDeletedAt(null);
        user.setIsActive(true);
        user.setSuspensionReason(null);
        user.setAccountLockedUntil(null);

        vendor = vendorRepository.save(vendor);
        userRepository.save(user);

        adminActionHistoryService.recordAction(
            AdminActionTargetType.VENDOR,
            vendor.getId(),
            vendor.getBusinessName(),
            AdminActionType.RESTORE,
            "Vendor access restored",
            adminUserId);

        log.info("Vendor restored. Vendor ID: {}, Admin ID: {}", vendorId, admin.getId());
        return convertToDto(vendor);
    }

    /**
     * Get all vendors (with pagination and filtering)
     */
    @Transactional(readOnly = true)
    public Page<VendorDto> getAllVendors(VendorStatus status, Pageable pageable) {
        Page<Vendor> vendors;
        
        if (status != null) {
            vendors = vendorRepository.findByStatus(status, pageable);
        } else {
            vendors = vendorRepository.findAll(pageable);
        }
        
        return vendors.map(this::convertToDto);
    }

    /**
     * Get pending vendor applications (Admin)
     */
    @Transactional(readOnly = true)
    public Page<VendorDto> getPendingApplications(Pageable pageable) {
        return vendorRepository.findByStatus(VendorStatus.PENDING, pageable)
            .map(this::convertToDto);
    }

    /**
     * Get vendor dashboard statistics
     */
    @Transactional(readOnly = true)
    public VendorDashboardDto getVendorDashboard(Long vendorId) {
        Vendor vendor = vendorRepository.findById(vendorId)
            .orElseThrow(() -> new PaymentException("Vendor not found", "VENDOR_NOT_FOUND"));
        
        Long totalProducts = productRepository.countByVendorIdAndNotDeleted(vendorId);
        Long activeProducts = productRepository.countActiveByVendorIdAndNotDeleted(vendorId);

        return VendorDashboardDto.builder()
            .totalSales(vendor.getTotalSales())
            .totalOrders(vendor.getTotalOrders())
            .pendingPayout(vendor.getPendingPayout())
            .lastPayoutAt(vendor.getLastPayoutAt())
            .commissionRate(vendor.getCommissionRate())
            .totalProducts(totalProducts != null ? totalProducts : 0L)
            .activeProducts(activeProducts != null ? activeProducts : 0L)
            .averageRating(vendor.getRating())
            .totalReviews(vendor.getTotalReviews())
            .build();
    }

    /**
     * Convert Vendor entity to DTO
     */
    private VendorDto convertToDto(Vendor vendor) {
        return VendorDto.builder()
            .id(vendor.getId())
            .userId(vendor.getUser().getId())
            .businessName(vendor.getBusinessName())
            .description(vendor.getDescription())
            .businessEmail(vendor.getBusinessEmail())
            .businessPhone(vendor.getBusinessPhone())
            .businessAddress(vendor.getBusinessAddress())
            .businessZipCode(vendor.getBusinessZipCode())
            .shopPincode(vendor.getShopPincode())
            .website(vendor.getWebsite())
            .logoUrl(vendor.getLogoUrl())
            .taxId(vendor.getTaxId())
            .gstinNumber(vendor.getGstinNumber())
            .fassaiNumber(vendor.getFassaiNumber())
            .shopCertificateNumber(vendor.getShopCertificateNumber())
            .businessRegistrationNumber(vendor.getBusinessRegistrationNumber())
            .businessLicense(vendor.getBusinessLicense())
            .businessType(vendor.getBusinessType())
            .vendorPhotoUrl(vendor.getVendorPhotoUrl())
            .vendorSignatureUrl(vendor.getVendorSignatureUrl())
            .documents(vendor.getDocuments().stream()
                .map(this::convertDocumentToDto)
                .toList())
            .status(vendor.getStatus())
            .isDeleted(vendor.getIsDeleted())
            .approvedAt(vendor.getApprovedAt())
            .approvedByName(vendor.getApprovedBy() != null ? 
                vendor.getApprovedBy().getFirstName() + " " + vendor.getApprovedBy().getLastName() : null)
            .rejectionReason(vendor.getRejectionReason())
            .kycVerifiedAt(vendor.getKycVerifiedAt())
            .returnPolicy(vendor.getReturnPolicy())
            .shippingPolicy(vendor.getShippingPolicy())
            .minimumOrderValue(vendor.getMinimumOrderValue())
            .freeShippingThreshold(vendor.getFreeShippingThreshold())
            .rating(vendor.getRating())
            .totalReviews(vendor.getTotalReviews())
            .totalOrders(vendor.getTotalOrders())
            .totalSales(vendor.getTotalSales())
            .commissionRate(vendor.getCommissionRate())
            .pendingPayout(vendor.getPendingPayout())
            .lastPayoutAt(vendor.getLastPayoutAt())
            .bankAccountNumber(maskBankAccount(vendor.getBankAccountNumber()))
            .bankName(vendor.getBankName())
            .bankBranch(vendor.getBankBranch())
            .ifscCode(vendor.getIfscCode())
            .accountHolderName(vendor.getAccountHolderName())
            .createdAt(vendor.getCreatedAt())
            .updatedAt(vendor.getUpdatedAt())
            .build();
    }

    private String maskBankAccount(String bankAccountNumber) {
        if (bankAccountNumber == null || bankAccountNumber.isBlank()) {
            return bankAccountNumber;
        }

        String normalized = bankAccountNumber.trim();
        if (normalized.length() <= 4) {
            return "*".repeat(normalized.length());
        }

        String lastFour = normalized.substring(normalized.length() - 4);
        return "*".repeat(normalized.length() - 4) + lastFour;
    }

    private com.localcart.dto.vendor.VendorDocumentDto convertDocumentToDto(VendorDocument document) {
        return com.localcart.dto.vendor.VendorDocumentDto.builder()
                .id(document.getId())
                .documentType(document.getDocumentType())
                .documentUrl(document.getDocumentUrl())
                .fileName(document.getFileName())
                .fileSize(document.getFileSize())
                .mimeType(document.getMimeType())
                .verificationStatus(document.getVerificationStatus())
                .verifiedAt(document.getVerifiedAt())
                .verificationComments(document.getVerificationComments())
                .documentNumber(document.getDocumentNumber())
                .expiryDate(document.getExpiryDate())
                .uploadNotes(document.getUploadNotes())
                .createdAt(document.getCreatedAt())
                .updatedAt(document.getUpdatedAt())
                .build();
    }

    /**
     * Check if vendor can add items (must be APPROVED)
     */
    public boolean canAddItems(Long vendorId) {
        Vendor vendor = vendorRepository.findById(vendorId)
            .orElseThrow(() -> new PaymentException("Vendor not found", "VENDOR_NOT_FOUND"));
        return vendor.getStatus() == VendorStatus.APPROVED;
    }

    /**
     * Search vendors by pincode
     */
    @Transactional(readOnly = true)
    public java.util.List<VendorDto> searchByPincode(String pincode) {
        java.util.List<Vendor> vendors = vendorRepository.findApprovedVendorsByPincode(pincode);
        return vendors.stream()
            .map(this::convertToDto)
            .toList();
    }

    /**
     * Search vendors by pincode and keyword
     */
    @Transactional(readOnly = true)
    public java.util.List<VendorDto> searchByPincodeAndKeyword(String pincode, String keyword) {
        java.util.List<Vendor> vendors = vendorRepository.searchByPincodeAndKeyword(pincode, keyword);
        return vendors.stream()
            .map(this::convertToDto)
            .toList();
    }
}


package com.backend.cctvecommerce.service.admin;

import com.backend.cctvecommerce.entity.Product;
import com.backend.cctvecommerce.exception.ResourceNotFoundException;
import com.backend.cctvecommerce.repository.ProductRepository;
import com.backend.cctvecommerce.dto.admin.AdminProductRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class AdminProductService {

    @Autowired
    private ProductRepository productRepository;

    public List<Product> getAllProducts() {
        return productRepository.findAll(Sort.by(Sort.Direction.DESC, "id"));
    }

    public @org.springframework.lang.NonNull Product getProductById(@org.springframework.lang.NonNull Long id) {
        return productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + id));
    }

    public Product createProduct(AdminProductRequest request) {
        Product product = new Product();
        updateProductFields(product, request);
        return productRepository.save(product);
    }

    public Product updateProduct(@org.springframework.lang.NonNull Long id, AdminProductRequest request) {
        Product product = getProductById(id);
        updateProductFields(product, request);
        return productRepository.save(product);
    }

    public void deleteProduct(@org.springframework.lang.NonNull Long id) {
        Product product = getProductById(id);
        productRepository.delete(product);
    }

    private String normalizeAndValidateImageUrl(String imageUrl) {
        if (imageUrl == null || imageUrl.trim().isEmpty()) {
            throw new IllegalArgumentException("Product image URL is required");
        }
        List<String> validUrls = new ArrayList<>();
        for (String rawUrl : imageUrl.split(",")) {
            if (rawUrl == null) {
                continue;
            }
            String trimmed = rawUrl.trim();
            if (!trimmed.isEmpty()) {
                if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
                    throw new IllegalArgumentException("Product image URL must start with http:// or https://");
                }
                validUrls.add(trimmed);
            }
        }
        if (validUrls.isEmpty()) {
            throw new IllegalArgumentException("Product image URL cannot be empty");
        }
        return String.join(",", validUrls);
    }

    private void updateProductFields(Product product, AdminProductRequest request) {
        String normalizedImages = normalizeAndValidateImageUrl(request.getImageUrl());
        product.setName(request.getName() != null ? request.getName().trim() : null);
        product.setDescription(request.getDescription() != null ? request.getDescription().trim() : null);
        product.setPrice(request.getPrice());
        product.setStock(request.getStock());
        product.setImageUrl(normalizedImages);
        product.setBrand(request.getBrand() != null ? request.getBrand().trim() : null);
        product.setCategory(request.getCategory() != null ? request.getCategory().trim() : null);
        product.setShippingTax(request.getShippingTax() != null ? request.getShippingTax() : 0.0);
        product.setGst(request.getGst() != null ? request.getGst() : 0.0);
    }
}

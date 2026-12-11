package com.ecommerce.server.service;

import com.ecommerce.server.dto.brand.BrandRequest;
import com.ecommerce.server.dto.brand.BrandResponse;
import com.ecommerce.server.entity.Brand;
import com.ecommerce.server.repository.BrandRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class BrandService {
    private final BrandRepository brandRepository;

    public BrandService(BrandRepository brandRepository) {
        this.brandRepository = brandRepository;
    }

    public List<BrandResponse> findAll() {
        return brandRepository.findAll().stream().map(this::toResponse).toList();
    }

    public BrandResponse findById(Long id) {
        return toResponse(getById(id));
    }

    @Transactional
    public BrandResponse create(BrandRequest request) {
        String name = request.name().trim();
        boolean exists = brandRepository.findAll().stream()
                .anyMatch(b -> b.getName().equalsIgnoreCase(name));
        if (exists) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A brand with this name already exists");
        }
        Brand brand = new Brand(name);
        return toResponse(brandRepository.save(brand));
    }

    @Transactional
    public BrandResponse update(Long id, BrandRequest request) {
        Brand brand = getById(id);
        String name = request.name().trim();
        boolean exists = brandRepository.findAll().stream()
                .anyMatch(b -> !b.getId().equals(id) && b.getName().equalsIgnoreCase(name));
        if (exists) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A brand with this name already exists");
        }
        brand.setName(name);
        return toResponse(brandRepository.save(brand));
    }

    @Transactional
    public void delete(Long id) {
        Brand brand = getById(id);
        brandRepository.delete(brand);
    }

    private Brand getById(Long id) {
        return brandRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Brand not found"));
    }

    private BrandResponse toResponse(Brand brand) {
        return new BrandResponse(brand.getId(), brand.getName());
    }
}

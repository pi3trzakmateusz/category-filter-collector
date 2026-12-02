package com.filtercollector.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "host")
public class HostEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 253)
    private String name;

    @Column(nullable = false, length = 50)
    private String retailer;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected HostEntity() {
    }

    public HostEntity(String name, String retailer, Instant createdAt) {
        this.name = name;
        this.retailer = retailer;
        this.createdAt = createdAt;
    }

    public void assignRetailer(String retailer) {
        this.retailer = retailer;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getRetailer() {
        return retailer;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

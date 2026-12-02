package com.filtercollector.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "filter_attribute")
public class FilterAttributeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "filter_id", nullable = false)
    private ScrapeFilterEntity filter;

    @Column(nullable = false)
    private int position;

    @Column(nullable = false, length = 1000)
    private String value;

    @Column(name = "product_count")
    private Integer productCount;

    protected FilterAttributeEntity() {
    }

    public FilterAttributeEntity(ScrapeFilterEntity filter, int position, String value, Integer productCount) {
        this.filter = filter;
        this.position = position;
        this.value = value;
        this.productCount = productCount;
    }

    public Long getId() {
        return id;
    }

    public int getPosition() {
        return position;
    }

    public String getValue() {
        return value;
    }

    public Integer getProductCount() {
        return productCount;
    }
}

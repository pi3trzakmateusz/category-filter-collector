package com.filtercollector.persistence;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.filtercollector.scraping.FilterType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "scrape_filter")
public class ScrapeFilterEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "scrape_id", nullable = false)
    private ScrapeEntity scrape;

    @Column(nullable = false)
    private int position;

    @Column(nullable = false, length = 1000)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private FilterType type;

    @Column(length = 50)
    private String unit;

    @Column(name = "min_value")
    private BigDecimal minValue;

    @Column(name = "max_value")
    private BigDecimal maxValue;

    @OneToMany(mappedBy = "filter", cascade = CascadeType.PERSIST)
    @OrderBy("position")
    private List<FilterAttributeEntity> attributes = new ArrayList<>();

    protected ScrapeFilterEntity() {
    }

    public ScrapeFilterEntity(ScrapeEntity scrape, int position, String name, FilterType type,
                              String unit, BigDecimal minValue, BigDecimal maxValue) {
        this.scrape = scrape;
        this.position = position;
        this.name = name;
        this.type = type;
        this.unit = unit;
        this.minValue = minValue;
        this.maxValue = maxValue;
    }

    public void addAttribute(FilterAttributeEntity attribute) {
        attributes.add(attribute);
    }

    public Long getId() {
        return id;
    }

    public int getPosition() {
        return position;
    }

    public String getName() {
        return name;
    }

    public FilterType getType() {
        return type;
    }

    public String getUnit() {
        return unit;
    }

    public BigDecimal getMinValue() {
        return minValue;
    }

    public BigDecimal getMaxValue() {
        return maxValue;
    }

    public List<FilterAttributeEntity> getAttributes() {
        return List.copyOf(attributes);
    }
}

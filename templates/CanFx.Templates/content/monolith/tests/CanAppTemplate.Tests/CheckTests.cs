using CanAppTemplate.Domain.Entities;

namespace CanAppTemplate.Tests;

/// <summary>Örnek test: aggregate'lerin alan kontrolleri. Kendi entity'lerinin testlerini bu projeye ekle.</summary>
public sealed class CheckTests
{
    [Fact]
    public void Required_rejects_empty_and_too_long_text()
    {
        Assert.Equal("required", Check.Required("  ", "Ad", 10)?.Code);
        Assert.Equal("max_length", Check.Required("çok uzun bir ad", "Ad", 5)?.Code);
        Assert.Null(Check.Required("Kalem", "Ad", 10));
    }

    [Fact]
    public void Optional_accepts_empty_text()
    {
        Assert.Null(Check.Optional(null, "Not", 5));
        Assert.Null(Check.Optional("kısa", "Not", 5));
        Assert.Equal("max_length", Check.Optional("çok uzun bir not", "Not", 5)?.Code);
    }

    [Fact]
    public void Numbers_are_checked_against_their_limits()
    {
        Assert.Equal("positive", Check.Positive(0, "Adet")?.Code);
        Assert.Null(Check.Positive(1, "Adet"));
        Assert.Equal("not_negative", Check.NotNegative(-1m, "Fiyat")?.Code);
        Assert.Null(Check.NotNegative(0m, "Fiyat"));
        Assert.Equal("out_of_range", Check.Range(11, 1, 10, "Puan")?.Code);
        Assert.Null(Check.Range(10, 1, 10, "Puan"));
    }

    [Fact]
    public void Clean_trims_text()
    {
        Assert.Equal("Kalem", Check.Clean("  Kalem "));
        Assert.Null(Check.CleanOptional("   "));
        Assert.Equal("not", Check.CleanOptional(" not "));
    }
}

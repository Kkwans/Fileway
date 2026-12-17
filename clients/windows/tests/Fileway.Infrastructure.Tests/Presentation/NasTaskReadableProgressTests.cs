using System.Globalization;
using Fileway.Core.Contracts;
using Fileway.App;

namespace Fileway.Infrastructure.Tests.Presentation;

public sealed class NasTaskReadableProgressTests
{
    private static readonly AccountKey Account = new(Guid.Empty,Guid.Empty,"fixture");
    private static ServerTask Row => new(new(Account,"fixture"),"fixture","file.copy","running",
        ServerTaskStatus.Running,"fixture",DateTimeOffset.UnixEpoch,12,6,478_000_000,197_000_000);

    [Fact]
    public void BytesTakePrecedenceBothInPercentAndNumericProgress()
    {
        UnderChinese(() =>
        {
            string summary=NasTaskPresentationPolicy.ProgressText(Row);
            Assert.Equal("41% · 197 / 478 MB · 6 / 12 项",summary);
            Assert.InRange(NasTaskPresentationPolicy.ProgressFraction(Row)!.Value,.41,.42);
            Assert.Contains("项目：6 / 12",NasTaskPresentationPolicy.ExactProgressText(Row),StringComparison.Ordinal);
            Assert.Contains("字节：197,000,000 / 478,000,000",NasTaskPresentationPolicy.ExactProgressText(Row),StringComparison.Ordinal);
        });
    }

    [Fact]
    public void UnknownTotalsExposeActivityWithoutFakePercentageOrMaximum()
    {
        UnderChinese(() =>
        {
            var unknown=Row with { TotalBytes=0, ProcessedBytes=1_100, TotalItems=0, ProcessedItems=3 };
            Assert.Equal("已处理 1.1 KB · 已处理 3 项",NasTaskPresentationPolicy.ProgressText(unknown));
            Assert.Contains("总量未报告",NasTaskPresentationPolicy.ExactProgressText(unknown),StringComparison.Ordinal);
            Assert.Null(NasTaskPresentationPolicy.ProgressFraction(unknown));
            Assert.Equal("25% · 已处理 1.1 KB · 3 / 12 项",
                NasTaskPresentationPolicy.ProgressText(unknown with {TotalItems=12}));
        });
    }

    [Fact]
    public void LongOverflowValuesDoNotWrapOrReadAsComplete()
    {
        UnderChinese(() =>
        {
            var beyond=Row with { TotalBytes=9_000_000_000_000_000_000L, ProcessedBytes=long.MaxValue };
            Assert.StartsWith("超出预计总量 · 9.22 / 9 EB",NasTaskPresentationPolicy.ProgressText(beyond),StringComparison.Ordinal);
            Assert.Equal(1,NasTaskPresentationPolicy.ProgressFraction(beyond));
            Assert.Contains("9,223,372,036,854,775,807",NasTaskPresentationPolicy.ExactProgressText(beyond),StringComparison.Ordinal);
            var less=Row with { TotalBytes=long.MaxValue, ProcessedBytes=long.MaxValue-1 };
            Assert.StartsWith("99%",NasTaskPresentationPolicy.ProgressText(less),StringComparison.Ordinal);
        });
    }

    [Fact]
    public void RecognizedPartialAndUnrecognizedStatesDoNotInventCompletion()
    {
        UnderChinese(() =>
        {
            var tiny=Row with {TotalBytes=long.MaxValue,ProcessedBytes=1};
            Assert.StartsWith("<1% · <0.01",NasTaskPresentationPolicy.ProgressText(tiny),StringComparison.Ordinal);
            var unknown=Row with {Status=ServerTaskStatus.Unknown,RawStatus="future-wire-state"};
            Assert.DoesNotContain("%",NasTaskPresentationPolicy.ProgressText(unknown),StringComparison.Ordinal);
            Assert.Equal("未知状态，请核实",NasTaskPresentationPolicy.StatusText(unknown));
        });
    }

    private static void UnderChinese(Action run)
    {
        CultureInfo old=CultureInfo.CurrentCulture;
        try { CultureInfo.CurrentCulture=CultureInfo.GetCultureInfo("zh-CN"); run(); }
        finally { CultureInfo.CurrentCulture=old; }
    }
}

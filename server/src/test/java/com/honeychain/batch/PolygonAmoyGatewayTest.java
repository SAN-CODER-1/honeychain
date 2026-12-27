package com.honeychain.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.Test;

class PolygonAmoyGatewayTest {

    private static final BigInteger GWEI = BigInteger.valueOf(1_000_000_000L);
    private static final BigInteger MAX_PRIORITY = BigInteger.valueOf(30).multiply(GWEI);
    private static final BigInteger MAX_FEE = BigInteger.valueOf(100).multiply(GWEI);

    @Test
    void computesEip1559FeesFromBaseFeeAndRewardPercentile() {
        List<BigInteger> baseFees = List.of(BigInteger.valueOf(8).multiply(GWEI), BigInteger.valueOf(10).multiply(GWEI));
        List<List<BigInteger>> rewards = List.of(List.of(BigInteger.valueOf(2).multiply(GWEI)));

        PolygonAmoyGateway.FeeData fees = PolygonAmoyGateway.computeEip1559Fees(
                baseFees, rewards, MAX_PRIORITY, MAX_FEE, MAX_PRIORITY);

        assertThat(fees).isNotNull();
        assertThat(fees.maxPriorityFeePerGas()).isEqualTo(BigInteger.valueOf(2).multiply(GWEI));
        assertThat(fees.maxFeePerGas()).isEqualTo(BigInteger.valueOf(22).multiply(GWEI));
    }

    @Test
    void capsPriorityAndTotalFeeAtConfiguredLimits() {
        List<BigInteger> baseFees = List.of(BigInteger.valueOf(60).multiply(GWEI));
        List<List<BigInteger>> rewards = List.of(List.of(BigInteger.valueOf(80).multiply(GWEI)));

        PolygonAmoyGateway.FeeData fees = PolygonAmoyGateway.computeEip1559Fees(
                baseFees, rewards, MAX_PRIORITY, MAX_FEE, MAX_PRIORITY);

        assertThat(fees).isNotNull();
        assertThat(fees.maxPriorityFeePerGas()).isEqualTo(MAX_PRIORITY);
        assertThat(fees.maxFeePerGas()).isEqualTo(MAX_FEE);
    }

    @Test
    void fallsBackToDefaultPriorityWhenRewardsAreMissing() {
        List<List<BigInteger>> rewards = List.of(List.of());

        PolygonAmoyGateway.FeeData fees = PolygonAmoyGateway.computeEip1559Fees(
                List.of(BigInteger.valueOf(10).multiply(GWEI)), rewards, MAX_PRIORITY, MAX_FEE, MAX_PRIORITY);

        assertThat(fees).isNotNull();
        assertThat(fees.maxPriorityFeePerGas()).isEqualTo(MAX_PRIORITY);
        assertThat(fees.maxFeePerGas()).isEqualTo(BigInteger.valueOf(50).multiply(GWEI));
    }

    @Test
    void returnsNullWhenBaseFeeIsMissingOrExceedsCap() {
        assertThat(PolygonAmoyGateway.computeEip1559Fees(
                List.of(), List.of(), MAX_PRIORITY, MAX_FEE, MAX_PRIORITY)).isNull();
        assertThat(PolygonAmoyGateway.computeEip1559Fees(
                List.of(BigInteger.valueOf(150).multiply(GWEI)), List.of(), MAX_PRIORITY, MAX_FEE, MAX_PRIORITY))
                .isNull();
        assertThat(PolygonAmoyGateway.computeEip1559Fees(
                List.of(BigInteger.TEN), List.of(), BigInteger.ZERO, MAX_FEE, MAX_PRIORITY)).isNull();
    }

    @Test
    void legacyGasPriceIsBufferedAndBoundedByCap() {
        assertThat(PolygonAmoyGateway.capLegacyGasPrice(BigInteger.valueOf(2).multiply(GWEI), MAX_FEE))
                .isEqualTo(BigInteger.valueOf(2_500_000_000L));
        assertThat(PolygonAmoyGateway.capLegacyGasPrice(BigInteger.valueOf(200).multiply(GWEI), MAX_FEE))
                .isEqualTo(MAX_FEE);
        assertThat(PolygonAmoyGateway.capLegacyGasPrice(null, BigInteger.valueOf(10).multiply(GWEI)))
                .isEqualTo(BigInteger.valueOf(10).multiply(GWEI));
        assertThat(PolygonAmoyGateway.capLegacyGasPrice(null, MAX_FEE))
                .isEqualTo(BigInteger.valueOf(30).multiply(GWEI));
    }
}

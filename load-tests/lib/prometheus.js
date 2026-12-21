// Minimal Prometheus text exposition parser for Micrometer counters.
// Used by market-maker tests to report quoting activity while actuator
// endpoints are being load-tested.

export function metricSum(text, metricName) {
  if (!text) {
    return 0;
  }
  let sum = 0;
  String(text)
    .split('\n')
    .forEach((line) => {
      if (!line || line.charAt(0) === '#') {
        return;
      }
      const match = line.match(/^([a-zA-Z_:][a-zA-Z0-9_:]*)(?:\{[^}]*\})?\s+([^\s]+)/);
      if (!match || match[1] !== metricName) {
        return;
      }
      const value = Number(match[2]);
      if (!isNaN(value)) {
        sum += value;
      }
    });
  return sum;
}

export function parseMarketMakerMetrics(text) {
  return {
    ordersPlaced: metricSum(text, 'mm_orders_placed_total'),
    cyclesFinished: metricSum(text, 'mm_cycle_finished_total'),
    quoteFailures: metricSum(text, 'mm_quote_failures_total'),
    foreignQuotes: metricSum(text, 'mm_foreign_quotes_total'),
    inventoryUnavailable: metricSum(text, 'mm_inventory_unavailable_total'),
  };
}

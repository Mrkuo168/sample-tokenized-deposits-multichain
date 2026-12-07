import { APIGatewayProxyEvent, APIGatewayProxyResult } from "aws-lambda";
import { CHAIN, parseChain } from "../../lib/constants";
import { getAdapter } from "../../lib/chains";

/**
 * GET /chain/{token,balance,executed,block}?chain=besu|canton
 * Defaults to Besu, so existing clients and the dashboard keep working.
 * On Canton, `address` is a party id and `block` returns the ledger-end offset.
 */
export async function handler(event: APIGatewayProxyEvent): Promise<APIGatewayProxyResult> {
  try {
    const path = event.path;
    const params = event.queryStringParameters || {};
    let chain;
    try {
      chain = parseChain(params.chain, CHAIN.BESU);
    } catch (err: any) {
      return respond(400, { error: err.message });
    }
    const adapter = getAdapter(chain);

    if (path === "/chain/token") {
      return respond(200, await adapter.tokenInfo());
    } else if (path === "/chain/balance") {
      if (!params.address) return respond(400, { error: "address query param required" });
      const b = await adapter.balanceOf(params.address);
      return respond(200, { chain, address: b.holder, balance: b.balance, balanceRaw: b.balanceRaw });
    } else if (path === "/chain/executed") {
      if (!params.instructionId) return respond(400, { error: "instructionId query param required" });
      const executed = await adapter.isExecuted(params.instructionId);
      return respond(200, { chain, instructionId: params.instructionId, executed });
    } else if (path === "/chain/block") {
      const height = await adapter.height();
      return respond(200, { chain, blockNumber: Number(height) });
    }

    return respond(400, { error: "Unknown path. Use /chain/token, /chain/balance, /chain/executed, /chain/block" });
  } catch (err: any) {
    console.error("Chain reader error:", err);
    return respond(500, { error: err.message });
  }
}

function respond(statusCode: number, body: object): APIGatewayProxyResult {
  return {
    statusCode,
    headers: {
      "Content-Type": "application/json",
      "Access-Control-Allow-Origin": "*",
    },
    body: JSON.stringify(body),
  };
}

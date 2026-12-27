require("@nomicfoundation/hardhat-toolbox");

const rpcUrl = process.env.POLYGON_AMOY_RPC_URL || "https://rpc-amoy.polygon.technology";
const signerKey = process.env.POLYGON_SIGNER_PRIVATE_KEY || "";
const accounts = signerKey ? [signerKey] : [];

/** @type import('hardhat/config').HardhatUserConfig */
module.exports = {
  paths: {
    sources: "./src",
    tests: "./test",
  },
  solidity: {
    version: "0.8.24",
    settings: {
      optimizer: { enabled: true, runs: 200 },
    },
  },
  networks: {
    hardhat: {
      chainId: 31337,
    },
    amoy: {
      url: rpcUrl,
      chainId: 80002,
      accounts,
    },
  },
};

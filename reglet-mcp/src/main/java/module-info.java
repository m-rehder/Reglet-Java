/** The Reglet MCP server over stdio (ADR-0045); JSON-RPC is written by hand, so the server has no dependencies. */
module com.maganati.reglet.mcp {
    requires com.maganati.reglet;
    requires com.maganati.reglet.css;
    requires com.maganati.reglet.imaging;
    requires com.maganati.reglet.xlsx;
    requires com.maganati.reglet.ods;
    requires com.maganati.reglet.validation;

    exports com.maganati.reglet.mcp;
}

#include "pcap.h"

int pcap_findalldevs(pcap_if_t **alldevs, char *errbuf) { if (alldevs) *alldevs = 0; if (errbuf) errbuf[0] = 0; return -1; }
void pcap_freealldevs(pcap_if_t *alldevs) { (void)alldevs; }
pcap_t *pcap_open_live(const char *d, int s, int p, int t, char *e) { (void)d;(void)s;(void)p;(void)t; if (e) e[0]=0; return 0; }
void pcap_close(pcap_t *p) { (void)p; }
int pcap_setnonblock(pcap_t *p, int n, char *e) { (void)p;(void)n;(void)e; return -1; }
int pcap_sendpacket(pcap_t *p, const u_char *b, int s) { (void)p;(void)b;(void)s; return -1; }
int pcap_dispatch(pcap_t *p, int c, pcap_handler cb, u_char *u) { (void)p;(void)c;(void)cb;(void)u; return -1; }
void pcap_breakloop(pcap_t *p) { (void)p; }
char *pcap_geterr(pcap_t *p) { (void)p; return (char*)""; }
const char *pcap_lib_version(void) { return "stub"; }

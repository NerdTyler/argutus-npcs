package com.argutus.npcs.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Persistent NPC record. Bukkit-free; the store serialises via toMap/fromMap. */
public final class NpcRecord {
    private UUID id; private NpcKind kind; private NpcRole role;
    private OwnerType ownerType; private String ownerId; private String name;
    private String race; private String subrace; private String trait; private int level; private long xp;
    private String homeClaim; private String bedRef; private double wage;
    private int unpaidDays; private NpcState state; private double purseBalance;
    private String entityRef; private String anchorRef; private String zoneRef; private String chestRef;
    // v1.1: generations / health / faith data fields (SPEC SS28). Faith and ideology are
    // stored here as the NPC-side record; ArgutusFaith's own store is authoritative when present.
    private int ageDays; private long createdDay; private double health;
    private String faith; private String ideology; private String parentA; private String parentB;
    private String partnerId; private boolean sick; private double education; private boolean playerLineage; private String ambassadorTo; private boolean marriageRegistered; private boolean registeredLineage; private String lineId; private String marriedLineId; private String fosterHost; private String fosterStatus;
    // §25.11 espionage cover state — rides this same map-based store (pre-provisioned in v1.1, SPEC §25.11).
    // The citizen physically LIVES in coverTarget (owner = target faction); coverHandler runs them.
    private String coverHandler; private String coverTarget; private String coverMission; private long coverPlantedDay; private int coverDays; private boolean coverTurned;
    // §36 (1.5.0): the town this citizen/worker belongs to. "" = the faction's capital
    // (the capital town's id IS the faction id, so blank and capital are the same read).
    private String townId;
    // §37 (1.5.2): performed LIVE work since the last daily cycle. Set by the live work
    // path (doWork / builder build step); the daily away-work pass simulates only
    // records whose flag is clear, then clears every flag (no double-dipping).
    private boolean liveWorked;
    // §40 (1.5.5): the baker's auto-find wheat toggle. Default ON (absent key = ON):
    // the baker sources wheat across his town's storage; OFF restricts him to his
    // personally assigned chest (material chest when none is assigned).
    private boolean bakerAutoFind;
    // §41 (1.5.6): donor provenance — who GIFTED this citizen to the town (the §38
    // releaser's UUID + the name they bore at gift time). Blank on every record that
    // was never released; permanent once set (a gift's attribution does not wash off).
    private String giftedBy; private String giftedByName;
    // §63 (1.5.21): secular tourism — the citizen's live trip (phase "" = home) and the
    // trip report they may bark on return. Destination facts are snapshotted at departure
    // so the stay, the verdict and the gazette line never depend on later lookups.
    private String tourDest; private String tourDestName; private String tourDestFaction; private String tourPhase;
    private long tourPhaseDay; private int tourTravelDays; private int tourStayDays; private double tourSpent;
    private String tourDraw; private long tourCooldownUntil; private String tourReport; private long tourReportUntil;
    // §66 (1.5.24): injury — the persistent MARK (injCount never decreases; it is the
    // third-strike ledger) plus the live injury being recovered from: days left,
    // severity, the care path actually received ("" = not injured; HOME / STATION /
    // STATION_UNSTAFFED / TEMPLE per InjuryMath.Care), the town providing the care
    // ("" = home town) and the station project serving them ("" unless STATION*).
    private int injCount; private int injDays; private String injSeverity; private String injCare;
    private String injCareTown; private String injStation;
    // §69 (1.5.34): the trip's LODGING assignment, made at arrival and held
    // for the whole stay: kind "" (unlodged — the trip is byte-identical to
    // shipped §63) / HOTEL / BNB, plus the house's id (project id / unit id).
    private String tourLodgeKind; private String tourLodgeId;
    // §83 (1.5.46): the ZOMBIE EXISTENCE. A flag, not a state: the record's
    // living state (ACTIVE, UNPAID_WARNING…) is its own business and the cure
    // restores it untouched; the flag says the record's one body is a zombie
    // villager that STANDS (§51.10 as amended by §83) — it draws no wage,
    // eats rotten flesh instead of bread, never fights its fellows, and
    // starves to a true death after zombie.starve-days fleshless days
    // (zombieFleshlessDays is that running count). Set by the reconciliation
    // sweep when a zombie-only body set is found; cleared by the cure, by a
    // villager body standing again, and at death.
    private boolean zombie; private int zombieFleshlessDays;

    public NpcRecord(UUID id, NpcKind kind, NpcRole role, OwnerType ownerType, String ownerId, String name){
        this.id=id; this.kind=kind; this.role=role; this.ownerType=ownerType; this.ownerId=ownerId; this.name=name;
        this.race="HUMAN"; this.subrace=""; this.trait="NONE"; this.level=1; this.xp=0; this.homeClaim=""; this.bedRef="";
        this.wage=0; this.unpaidDays=0; this.state=NpcState.ACTIVE; this.purseBalance=0;
        this.entityRef=""; this.anchorRef=""; this.zoneRef=""; this.chestRef="";
        this.ageDays=20; this.createdDay=-1; this.health=75.0;
        this.faith=""; this.ideology=""; this.parentA=""; this.parentB=""; this.partnerId=""; this.sick=false; this.education=0; this.playerLineage=false; this.ambassadorTo=""; this.marriageRegistered=true; this.registeredLineage=true; this.lineId=""; this.marriedLineId=""; this.fosterHost=""; this.fosterStatus="";
        this.coverHandler=""; this.coverTarget=""; this.coverMission=""; this.coverPlantedDay=-1; this.coverDays=0; this.coverTurned=false;
        this.townId=""; this.liveWorked=false; this.bakerAutoFind=true;
        this.giftedBy=""; this.giftedByName="";
        this.tourDest=""; this.tourDestName=""; this.tourDestFaction=""; this.tourPhase="";
        this.tourPhaseDay=-1; this.tourTravelDays=0; this.tourStayDays=0; this.tourSpent=0;
        this.tourDraw=""; this.tourCooldownUntil=-1; this.tourReport=""; this.tourReportUntil=-1;
        this.injCount=0; this.injDays=0; this.injSeverity=""; this.injCare=""; this.injCareTown=""; this.injStation="";
        this.tourLodgeKind=""; this.tourLodgeId="";
        this.zombie=false; this.zombieFleshlessDays=0;
    }
    public Map<String,Object> toMap(){
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("id",id.toString()); m.put("kind",kind.name()); m.put("role",role.name());
        m.put("owner-type",ownerType.name()); m.put("owner-id",ownerId); m.put("name",name);
        m.put("race",race); m.put("subrace",subrace); m.put("trait",trait); m.put("level",level); m.put("xp",xp);
        m.put("home-claim",homeClaim); m.put("bed",bedRef); m.put("wage",wage);
        m.put("unpaid-days",unpaidDays); m.put("state",state.name()); m.put("purse",purseBalance);
        m.put("entity",entityRef); m.put("anchor",anchorRef); m.put("zone",zoneRef); m.put("chest",chestRef);
        m.put("age-days",ageDays); m.put("created-day",createdDay); m.put("health",health);
        m.put("faith",faith); m.put("ideology",ideology); m.put("parent-a",parentA); m.put("parent-b",parentB);
        m.put("partner",partnerId); m.put("sick",sick); m.put("education",education); m.put("playerLineage",playerLineage); m.put("ambassadorTo",ambassadorTo); m.put("marriageRegistered",marriageRegistered); m.put("registeredLineage",registeredLineage); m.put("lineId",lineId); m.put("marriedLineId",marriedLineId); m.put("fosterHost",fosterHost); m.put("fosterStatus",fosterStatus);
        m.put("cover-handler",coverHandler); m.put("cover-target",coverTarget); m.put("cover-mission",coverMission); m.put("cover-planted-day",coverPlantedDay); m.put("cover-days",coverDays); m.put("cover-turned",coverTurned);
        m.put("town",townId); m.put("live-worked",liveWorked); m.put("baker-auto-find",bakerAutoFind);
        m.put("gifted-by",giftedBy); m.put("gifted-by-name",giftedByName);
        m.put("tour-dest",tourDest); m.put("tour-dest-name",tourDestName); m.put("tour-dest-faction",tourDestFaction); m.put("tour-phase",tourPhase);
        m.put("tour-phase-day",tourPhaseDay); m.put("tour-travel-days",tourTravelDays); m.put("tour-stay-days",tourStayDays); m.put("tour-spent",tourSpent);
        m.put("tour-draw",tourDraw); m.put("tour-cooldown-until",tourCooldownUntil); m.put("tour-report",tourReport); m.put("tour-report-until",tourReportUntil);
        m.put("inj-count",injCount); m.put("inj-days",injDays); m.put("inj-severity",injSeverity); m.put("inj-care",injCare); m.put("inj-care-town",injCareTown); m.put("inj-station",injStation);
        m.put("tour-lodge-kind",tourLodgeKind); m.put("tour-lodge-id",tourLodgeId);
        m.put("zombie",zombie); m.put("zombie-fleshless-days",zombieFleshlessDays); return m;
    }
    public static NpcRecord fromMap(Map<String,Object> m){
        NpcRecord r=new NpcRecord(UUID.fromString((String)m.get("id")),
            NpcKind.valueOf((String)m.get("kind")), NpcRole.valueOf((String)m.get("role")),
            OwnerType.valueOf((String)m.get("owner-type")), (String)m.get("owner-id"), (String)m.get("name"));
        r.race=(String)m.getOrDefault("race","HUMAN"); r.subrace=(String)m.getOrDefault("subrace",""); r.trait=(String)m.getOrDefault("trait","NONE");
        r.level=((Number)m.getOrDefault("level",1)).intValue(); r.xp=((Number)m.getOrDefault("xp",0)).longValue();
        r.homeClaim=(String)m.getOrDefault("home-claim",""); r.bedRef=(String)m.getOrDefault("bed","");
        r.wage=((Number)m.getOrDefault("wage",0)).doubleValue(); r.unpaidDays=((Number)m.getOrDefault("unpaid-days",0)).intValue();
        r.state=NpcState.valueOf((String)m.getOrDefault("state","ACTIVE"));
        r.purseBalance=((Number)m.getOrDefault("purse",0)).doubleValue();
        r.entityRef=(String)m.getOrDefault("entity",""); r.anchorRef=(String)m.getOrDefault("anchor","");
        r.zoneRef=(String)m.getOrDefault("zone",""); r.chestRef=(String)m.getOrDefault("chest","");
        r.ageDays=((Number)m.getOrDefault("age-days",20)).intValue(); r.createdDay=((Number)m.getOrDefault("created-day",-1)).longValue();
        r.health=((Number)m.getOrDefault("health",75.0)).doubleValue();
        r.faith=(String)m.getOrDefault("faith",""); r.ideology=(String)m.getOrDefault("ideology","");
        r.parentA=(String)m.getOrDefault("parent-a",""); r.parentB=(String)m.getOrDefault("parent-b","");
        r.partnerId=(String)m.getOrDefault("partner",""); r.sick=Boolean.TRUE.equals(m.get("sick")); r.education=m.get("education") instanceof Number n?n.doubleValue():0; r.playerLineage=Boolean.TRUE.equals(m.get("playerLineage")); r.ambassadorTo=(String)m.getOrDefault("ambassadorTo",""); r.marriageRegistered=!Boolean.FALSE.equals(m.get("marriageRegistered")); r.registeredLineage=!Boolean.FALSE.equals(m.get("registeredLineage")); r.lineId=(String)m.getOrDefault("lineId",""); r.marriedLineId=(String)m.getOrDefault("marriedLineId",""); r.fosterHost=(String)m.getOrDefault("fosterHost",""); r.fosterStatus=(String)m.getOrDefault("fosterStatus","");
        r.coverHandler=(String)m.getOrDefault("cover-handler",""); r.coverTarget=(String)m.getOrDefault("cover-target",""); r.coverMission=(String)m.getOrDefault("cover-mission",""); r.coverPlantedDay=m.get("cover-planted-day") instanceof Number cn?cn.longValue():-1; r.coverDays=m.get("cover-days") instanceof Number cd?cd.intValue():0; r.coverTurned=Boolean.TRUE.equals(m.get("cover-turned"));
        r.townId=(String)m.getOrDefault("town",""); r.liveWorked=Boolean.TRUE.equals(m.get("live-worked"));
        r.bakerAutoFind=!Boolean.FALSE.equals(m.get("baker-auto-find"));
        // §41: pre-1.5.6 records carry no provenance keys — absent reads blank (never gifted), never an error.
        r.giftedBy=(String)m.getOrDefault("gifted-by",""); r.giftedByName=(String)m.getOrDefault("gifted-by-name","");
        // §63: pre-1.5.21 records carry no tour keys — absent reads as "home, no report", never an error.
        r.tourDest=(String)m.getOrDefault("tour-dest",""); r.tourDestName=(String)m.getOrDefault("tour-dest-name",""); r.tourDestFaction=(String)m.getOrDefault("tour-dest-faction",""); r.tourPhase=(String)m.getOrDefault("tour-phase","");
        r.tourPhaseDay=m.get("tour-phase-day") instanceof Number tp?tp.longValue():-1; r.tourTravelDays=m.get("tour-travel-days") instanceof Number tt?tt.intValue():0; r.tourStayDays=m.get("tour-stay-days") instanceof Number ts?ts.intValue():0; r.tourSpent=m.get("tour-spent") instanceof Number tsp?tsp.doubleValue():0;
        r.tourDraw=(String)m.getOrDefault("tour-draw",""); r.tourCooldownUntil=m.get("tour-cooldown-until") instanceof Number tc?tc.longValue():-1; r.tourReport=(String)m.getOrDefault("tour-report",""); r.tourReportUntil=m.get("tour-report-until") instanceof Number tr?tr.longValue():-1;
        // §66: pre-1.5.24 records carry no injury keys — absent reads as "never injured", never an error.
        r.injCount=m.get("inj-count") instanceof Number ic?ic.intValue():0; r.injDays=m.get("inj-days") instanceof Number idy?idy.intValue():0; r.injSeverity=(String)m.getOrDefault("inj-severity",""); r.injCare=(String)m.getOrDefault("inj-care",""); r.injCareTown=(String)m.getOrDefault("inj-care-town",""); r.injStation=(String)m.getOrDefault("inj-station","");
        // §69: pre-1.5.34 records carry no lodging keys — absent reads as unlodged, never an error.
        r.tourLodgeKind=(String)m.getOrDefault("tour-lodge-kind",""); r.tourLodgeId=(String)m.getOrDefault("tour-lodge-id","");
        // §83: pre-1.5.46 records carry no zombie keys — absent reads as a living existence, never an error.
        r.zombie=Boolean.TRUE.equals(m.get("zombie")); r.zombieFleshlessDays=m.get("zombie-fleshless-days") instanceof Number zn?zn.intValue():0; return r;
    }
    public UUID id(){return id;} public NpcKind kind(){return kind;} public NpcRole role(){return role;}
    public void setKind(NpcKind v){kind=v;} public void setRole(NpcRole v){role=v;}
    public OwnerType ownerType(){return ownerType;} public String ownerId(){return ownerId;} public String name(){return name;}
    public void setOwnerType(OwnerType v){ownerType=v;} public void setOwnerId(String v){ownerId=v;}
    public String race(){return race;} public void setRace(String v){race=v;}
    public String subrace(){return subrace;} public void setSubrace(String v){subrace=v==null?"":v;}
    public String trait(){return trait;} public void setTrait(String v){trait=v;}
    public int level(){return level;} public void setLevel(int v){level=v;}
    public long xp(){return xp;} public void setXp(long v){xp=v;}
    public String homeClaim(){return homeClaim;} public void setHomeClaim(String v){homeClaim=v;}
    public String bedRef(){return bedRef;} public void setBedRef(String v){bedRef=v;}
    public double wage(){return wage;} public void setWage(double v){wage=v;}
    public int unpaidDays(){return unpaidDays;} public void setUnpaidDays(int v){unpaidDays=v;}
    public NpcState state(){return state;} public void setState(NpcState v){state=v;}
    public double purseBalance(){return purseBalance;} public void setPurseBalance(double v){purseBalance=v;}
    public String entityRef(){return entityRef;} public void setEntityRef(String v){entityRef=v==null?"":v;}
    public String anchorRef(){return anchorRef;} public void setAnchorRef(String v){anchorRef=v==null?"":v;}
    public String zoneRef(){return zoneRef;} public void setZoneRef(String v){zoneRef=v==null?"":v;}
    public String chestRef(){return chestRef;} public void setChestRef(String v){chestRef=v==null?"":v;}
    public int ageDays(){return ageDays;} public void setAgeDays(int v){ageDays=v;}
    public long createdDay(){return createdDay;} public void setCreatedDay(long v){createdDay=v;}
    public double health(){return health;} public void setHealth(double v){health=v;}
    public String faith(){return faith;} public void setFaith(String v){faith=v==null?"":v;}
    public String ideology(){return ideology;} public void setIdeology(String v){ideology=v==null?"":v;}
    public String parentA(){return parentA;} public void setParentA(String v){parentA=v==null?"":v;}
    public String parentB(){return parentB;} public void setParentB(String v){parentB=v==null?"":v;}
    public String partnerId(){return partnerId;} public void setPartnerId(String v){partnerId=v==null?"":v;}
    public boolean sick(){return sick;} public void setSick(boolean v){sick=v;}
    public double education(){return education;} public void setEducation(double v){education=v;}
    public boolean playerLineage(){return playerLineage;} public void setPlayerLineage(boolean v){playerLineage=v;}
    public String ambassadorTo(){return ambassadorTo;} public void setAmbassadorTo(String v){ambassadorTo=v==null?"":v;}
    public boolean marriageRegistered(){return marriageRegistered;} public void setMarriageRegistered(boolean v){marriageRegistered=v;}
    public boolean registeredLineage(){return registeredLineage;} public void setRegisteredLineage(boolean v){registeredLineage=v;}
    public String lineId(){return lineId;} public void setLineId(String v){lineId=v==null?"":v;}
    public String marriedLineId(){return marriedLineId;} public void setMarriedLineId(String v){marriedLineId=v==null?"":v;}
    public String fosterHost(){return fosterHost;} public void setFosterHost(String v){fosterHost=v==null?"":v;}
    public String fosterStatus(){return fosterStatus;} public void setFosterStatus(String v){fosterStatus=v==null?"":v;}
    public String coverHandler(){return coverHandler;} public void setCoverHandler(String v){coverHandler=v==null?"":v;}
    public String coverTarget(){return coverTarget;} public void setCoverTarget(String v){coverTarget=v==null?"":v;}
    public String coverMission(){return coverMission;} public void setCoverMission(String v){coverMission=v==null?"":v;}
    public long coverPlantedDay(){return coverPlantedDay;} public void setCoverPlantedDay(long v){coverPlantedDay=v;}
    public int coverDays(){return coverDays;} public void setCoverDays(int v){coverDays=v;}
    public boolean coverTurned(){return coverTurned;} public void setCoverTurned(boolean v){coverTurned=v;}
    public String townId(){return townId;} public void setTownId(String v){townId=v==null?"":v;}
    public boolean liveWorked(){return liveWorked;} public void setLiveWorked(boolean v){liveWorked=v;}
    public boolean bakerAutoFind(){return bakerAutoFind;} public void setBakerAutoFind(boolean v){bakerAutoFind=v;}
    public String giftedBy(){return giftedBy;} public void setGiftedBy(String v){giftedBy=v==null?"":v;}
    public String giftedByName(){return giftedByName;} public void setGiftedByName(String v){giftedByName=v==null?"":v;}
    /** True while this citizen is a planted agent (cover state live). */
    public boolean isAgent(){return !coverHandler.isBlank() && !coverTarget.isBlank();}
    public String tourDest(){return tourDest;} public void setTourDest(String v){tourDest=v==null?"":v;}
    public String tourDestName(){return tourDestName;} public void setTourDestName(String v){tourDestName=v==null?"":v;}
    public String tourDestFaction(){return tourDestFaction;} public void setTourDestFaction(String v){tourDestFaction=v==null?"":v;}
    public String tourPhase(){return tourPhase;} public void setTourPhase(String v){tourPhase=v==null?"":v;}
    public long tourPhaseDay(){return tourPhaseDay;} public void setTourPhaseDay(long v){tourPhaseDay=v;}
    public int tourTravelDays(){return tourTravelDays;} public void setTourTravelDays(int v){tourTravelDays=v;}
    public int tourStayDays(){return tourStayDays;} public void setTourStayDays(int v){tourStayDays=v;}
    public double tourSpent(){return tourSpent;} public void setTourSpent(double v){tourSpent=v;}
    public String tourDraw(){return tourDraw;} public void setTourDraw(String v){tourDraw=v==null?"":v;}
    public long tourCooldownUntil(){return tourCooldownUntil;} public void setTourCooldownUntil(long v){tourCooldownUntil=v;}
    public String tourReport(){return tourReport;} public void setTourReport(String v){tourReport=v==null?"":v;}
    public long tourReportUntil(){return tourReportUntil;} public void setTourReportUntil(long v){tourReportUntil=v;}
    /** True while a §63 trip is live (any phase). */
    public boolean touring(){return !tourPhase.isBlank();}
    public int injCount(){return injCount;} public void setInjCount(int v){injCount=Math.max(0,v);}
    public int injDays(){return injDays;} public void setInjDays(int v){injDays=Math.max(0,v);}
    public String injSeverity(){return injSeverity;} public void setInjSeverity(String v){injSeverity=v==null?"":v;}
    public String injCare(){return injCare;} public void setInjCare(String v){injCare=v==null?"":v;}
    public String injCareTown(){return injCareTown;} public void setInjCareTown(String v){injCareTown=v==null?"":v;}
    public String injStation(){return injStation;} public void setInjStation(String v){injStation=v==null?"":v;}
    /** §66: currently recovering from an injury (the mark — injCount — outlives this). */
    public boolean injured(){return injDays>0;}
    public String tourLodgeKind(){return tourLodgeKind;} public void setTourLodgeKind(String v){tourLodgeKind=v==null?"":v;}
    public String tourLodgeId(){return tourLodgeId;} public void setTourLodgeId(String v){tourLodgeId=v==null?"":v;}
    /** §69: this trip holds a lodging room (assigned at arrival, held for the whole stay). */
    public boolean lodged(){return !tourLodgeKind.isBlank();}
    public boolean zombie(){return zombie;} public void setZombie(boolean v){zombie=v;}
    public int zombieFleshlessDays(){return zombieFleshlessDays;} public void setZombieFleshlessDays(int v){zombieFleshlessDays=Math.max(0,v);}
}

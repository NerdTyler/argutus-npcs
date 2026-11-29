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
        m.put("gifted-by",giftedBy); m.put("gifted-by-name",giftedByName); return m;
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
        r.giftedBy=(String)m.getOrDefault("gifted-by",""); r.giftedByName=(String)m.getOrDefault("gifted-by-name",""); return r;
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
}
